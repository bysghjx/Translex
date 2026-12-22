package top.iencand.translex.client.translate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.translate.TranslationService.RequestPolicy;
import top.iencand.translex.client.util.I18nHelper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** One transport per wire request, independent cancellation and display state per subscriber. */
final class SharedTranslationRequests {
    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/Requests");
    private final TranslationRequester requester;
    private final Object requestLifecycleLock = new Object();
    private boolean closed;
    private final HashMap<RequestDeduplicationKey, PendingRequest> pendingRequests =
            new HashMap<>();

    SharedTranslationRequests(TranslationRequester requester) {
        this.requester = requester;
    }

    RequestHandle requestTracked(TranslationRequest request, RequestPolicy policy,
                                            Consumer<TranslationResult> callback) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(callback, "callback");

        RequestDeduplicationKey deduplicationKey = RequestDeduplicationKey.from(request);
        PendingRequest pending;
        PendingRequest.SubscriberState subscriber = null;
        boolean startRequest = false;
        synchronized (requestLifecycleLock) {
            if (closed) {
                pending = null;
            } else {
                pending = pendingRequests.get(deduplicationKey);
                if (pending == null) {
                    pending = new PendingRequest(deduplicationKey);
                    pendingRequests.put(deduplicationKey, pending);
                    startRequest = true;
                }
                subscriber = pending.subscribe(request, policy, callback);
            }
        }
        if (pending == null) {
            deliver(callback, new TranslationResult(request.cacheKey(), cancellationText(),
                    request.displayIdentifier(), null, TranslationResult.Status.CANCELLED, -1));
            return RequestHandle.NONE;
        }
        pending.drain();
        if (!startRequest || !pending.shouldStartTransport()) {
            requester.refreshPriority();
            PendingRequest.SubscriberState joined = subscriber;
            return () -> cancelSubscriber(joined);
        }
        PendingRequest started = pending;
        try {
            RequestHandle transportHandle = requester.requestTranslationCancellable(
                    request.apiKey(),
                    request.apiUrl(),
                    request.model(),
                    request.providerId(),
                    request.maxTokens(),
                    request.anthropicVersion(),
                    request.systemPrompt(),
                    request.optionalUserPrompt(),
                    request.userContent(),
                    request.cacheKey(),
                    request.displayIdentifier(),
                    request.temperature(),
                    request.structuredOutput(),
                    request.debugMode(),
                    new TranslationCallback() {
                        @Override public void onHttpSend(int retryCount) {
                            if (policy.onSend() != null) policy.onSend().accept(retryCount);
                        }
                        @Override public RequestPriority priority() { return started.priority(); }
                        @Override public boolean isStillNeeded() { return started.anyNeeded(); }
                        @Override public String preparePayload(String original) { return prepareAttempt(started); }
                        @Override public RequestUsage usage() {
                            var usage = policy.usage();
                            return policy.rows() == null ? usage : usage.withRows(policy.rows().size());
                        }
                        @Override public String traceFormat() { return policy.format(); }
                        @Override public String traceLines() { return policy.lines(); }

                        @Override public void onTranslationComplete(String cacheKey, String text,
                                                                    String displayId, String rawBody) {
                            onResult(new TranslationResult(cacheKey, text, displayId, rawBody));
                        }
                        @Override public void onResult(TranslationResult result) {
                            completeOrBroadcastProgress(started, result);
                        }
                    });
            started.installTransportHandle(transportHandle);
        } catch (RuntimeException exception) {
            // A provider/transport can fail before installing its async callback.
            // Finish every joined caller and release the key so a retry can start.
            // Exception messages can contain request headers or private endpoint data.
            LOGGER.warn("Translation request startup failed ({})", exception.getClass().getSimpleName());
            completeOrBroadcastProgress(pending, new TranslationResult(
                    request.cacheKey(), "§c" + I18nHelper.translate("translex.error.request_start"),
                    request.displayIdentifier(), null, TranslationResult.Status.FAILED, -1));
        }
        PendingRequest.SubscriberState joined = subscriber;
        return () -> cancelSubscriber(joined);
    }

    /**
     * Visibility can change during a network backoff. Inspect gates outside the registration lock,
     * then atomically replace the key and each subscriber's wire-to-original row mapping.
     */
    private String prepareAttempt(PendingRequest pending) {
        for (;;) {
            var active = pending.activeSubscribers();
            if (active.isEmpty()) return null;
            var selections = new ArrayList<BitSet>(active.size());
            BitSet union = new BitSet();
            int count = 0;
            boolean whole = false;
            for (var subscriber : active) {
                RequestPolicy policy = subscriber.policy;
                boolean needed = policy.needed().getAsBoolean();
                RequestRows rows = policy.rows();
                if (rows == null) {
                    whole |= needed;
                    selections.add(null);
                    continue;
                }
                count = rows.size();
                BitSet live = rows.active(needed);
                union.or(live);
                selections.add(live);
            }
            if (whole) union.set(0, count);
            List<Runnable> expired = new ArrayList<>();
            String payload;
            synchronized (requestLifecycleLock) {
                if (closed) return null;
                if (!active.equals(pending.activeSubscribers())) continue;
                payload = pending.key.userContent();
                if (count == 0) return whole ? payload : null;
                for (int i = 0; i < active.size(); i++) {
                    BitSet live = selections.get(i);
                    if (live != null && live.cardinality() != count) {
                        active.get(i).policy.rows().retain(union, live, expired);
                    }
                }
                if (union.isEmpty()) {
                    payload = null;
                } else if (union.cardinality() < count) {
                    payload = RequestRows.subset(payload, union);
                    pendingRequests.remove(pending.key, pending);
                    pending.key = pending.key.withContent(payload);
                    PendingRequest other = pendingRequests.putIfAbsent(pending.key, pending);
                    if (other != null) {
                        pending.transferTo(other);
                        payload = null;
                    }
                }
            }
            expired.forEach(Runnable::run);
            return payload;
        }
    }

    private boolean cancelSubscriber(PendingRequest.SubscriberState subscriber) {
        RequestHandle transportHandle = RequestHandle.NONE;
        PendingRequest pending;
        boolean cancelled;
        synchronized (requestLifecycleLock) {
            pending = subscriber.owner;
            cancelled = pending.cancelSubscriber(subscriber, cancelledResult());
            if (cancelled && pending.isAbandoned()) {
                pendingRequests.remove(pending.key, pending);
                transportHandle = pending.transportHandleToCancel();
            }
        }
        if (!cancelled) return false;
        try {
            transportHandle.cancel();
        } finally {
            pending.drain();
        }
        return true;
    }

    private static void deliver(Consumer<TranslationResult> callback, TranslationResult result) {
        try {
            callback.accept(result);
        } catch (RuntimeException exception) {
            LOGGER.warn("Translation result callback failed ({})", exception.getClass().getSimpleName());
        }
    }

    /**
     * 合并相同的底层 AI 请求，但保留每个调用方自己的缓存键和显示标识。
     *
     * <p>BatchDispatcher 仍然保留自己的业务去重和批处理；这里处理的是
     * Chat、Item 或其他未来入口在服务边界上的相同请求重合。</p>
     */
    private void completeOrBroadcastProgress(
            PendingRequest pending, TranslationResult response) {
        boolean terminal = !response.isRetryNotice();
        synchronized (requestLifecycleLock) {
            if (!pending.enqueue(response, terminal)) return;
            if (terminal) pendingRequests.remove(pending.key, pending);
        }
        pending.drain();
    }

    private static TranslationResult cancelledResult() {
        return new TranslationResult(null, cancellationText(), null, null, TranslationResult.Status.CANCELLED, -1);
    }

    private static String cancellationText() {
        return "§c" + I18nHelper.translate("translex.error.request_cancelled");
    }

    public void shutdown() {
        List<PendingRequest> outstanding;
        synchronized (requestLifecycleLock) {
            if (closed) return;
            closed = true;
            outstanding = List.copyOf(pendingRequests.values());
            pendingRequests.clear();
        }
        // Complete subscribers even when the transport is already unavailable.
        // No callback executes while holding the registration or pending-state lock.
        TranslationResult cancelled = cancelledResult();
        try {
            for (PendingRequest pending : outstanding) {
                pending.finishAll(cancelled);
                pending.transportHandleToCancel().cancel();
                pending.drain();
            }
        } finally {
            requester.shutdown();
        }
    }

    private record RequestDeduplicationKey(
            String apiKey,
            String apiUrl,
            String model,
            String providerId,
            int maxTokens,
            String anthropicVersion,
            String systemPrompt,
            String optionalUserPrompt,
            String userContent,
            double temperature,
            boolean structuredOutput,
            boolean debugMode) {

        private RequestDeduplicationKey withContent(String content) {
            return new RequestDeduplicationKey(apiKey, apiUrl, model, providerId, maxTokens, anthropicVersion,
                    systemPrompt, optionalUserPrompt, content, temperature, structuredOutput, debugMode);
        }

        private static RequestDeduplicationKey from(TranslationRequest request) {
            return new RequestDeduplicationKey(
                    request.apiKey(),
                    request.apiUrl(),
                    request.model(),
                    request.providerId(),
                    request.maxTokens(),
                    request.anthropicVersion(),
                    request.systemPrompt(),
                    request.optionalUserPrompt(),
                    request.userContent(),
                    request.temperature(),
                    request.structuredOutput(),
                    request.debugMode());
        }
    }

    private record Subscriber(
            String cacheKey,
            String displayIdentifier,
            Consumer<TranslationResult> callback) {

        private void accept(TranslationResult response) {
            deliver(callback, response.forSubscriber(cacheKey, displayIdentifier));
        }
    }

    private static final class PendingRequest {
        private RequestDeduplicationKey key;

        private PendingRequest(RequestDeduplicationKey key) { this.key = key; }

        private synchronized List<SubscriberState> activeSubscribers() {
            if (abandoned || completedResponse != null) return List.of();
            return subscribers.stream().filter(s -> s.active).toList();
        }

        /** Called under requestLifecycleLock, serializing new subscribers, cancellation and completion. */
        private synchronized void transferTo(PendingRequest target) {
            abandoned = true;
            completedResponse = cancelledResult();
            synchronized (target) {
                for (var state : subscribers) {
                    if (!state.active) continue;
                    state.owner = target;
                    target.subscribers.add(state);
                }
            }
            subscribers.clear();
        }

        private final List<SubscriberState> subscribers = new ArrayList<>();
        private final ArrayDeque<Delivery> deliveries = new ArrayDeque<>();
        private TranslationResult completedResponse;
        private RequestHandle transportHandle;
        private boolean abandoned;
        private boolean draining;

        private synchronized SubscriberState subscribe(
                TranslationRequest request, RequestPolicy policy, Consumer<TranslationResult> callback) {
            Subscriber subscriber = new Subscriber(request.cacheKey(), request.displayIdentifier(), callback);
            SubscriberState state = new SubscriberState(subscriber, policy);
            state.owner = this;
            if (completedResponse == null) {
                subscribers.add(state);
            } else {
                state.active = false;
                deliveries.addLast(new Delivery(List.of(state), completedResponse));
            }
            return state;
        }

        private synchronized RequestPriority priority() {
            var priority = RequestPriority.BACKGROUND;
            for (var s : subscribers) {
                if (s.active) priority = RequestPriority.higher(priority, s.policy.priority().get());
            }
            return priority;
        }

        private boolean anyNeeded() {
            List<SubscriberState> live;
            synchronized (this) {
                if (abandoned || completedResponse != null) return false;
                live = subscribers.stream().filter(s -> s.active).toList();
            }
            return live.stream().anyMatch(s -> s.policy.needed().getAsBoolean());
        }

        private synchronized boolean shouldStartTransport() {
            return completedResponse == null && !abandoned && subscribers.stream().anyMatch(s -> s.active);
        }

        private synchronized boolean cancelSubscriber(SubscriberState subscriber, TranslationResult cancelled) {
            if (subscriber == null || completedResponse != null || !subscriber.active) return false;
            subscriber.active = false;
            deliveries.addLast(new Delivery(List.of(subscriber), cancelled));
            if (subscribers.stream().noneMatch(s -> s.active)) {
                abandoned = true;
                completedResponse = cancelled;
            }
            return true;
        }

        private synchronized boolean isAbandoned() { return abandoned; }

        private synchronized RequestHandle transportHandleToCancel() {
            return transportHandle == null ? RequestHandle.NONE : transportHandle;
        }

        private void installTransportHandle(RequestHandle handle) {
            boolean cancel;
            RequestHandle installed = handle == null ? RequestHandle.NONE : handle;
            synchronized (this) {
                transportHandle = installed;
                cancel = abandoned;
            }
            if (cancel) installed.cancel();
        }

        /** Accept progress and terminal events in one order, then deliver outside this lock. */
        private synchronized boolean enqueue(TranslationResult response, boolean terminal) {
            if (completedResponse != null) return false;
            List<SubscriberState> active = subscribers.stream().filter(s -> s.active).toList();
            deliveries.addLast(new Delivery(active, response));
            if (terminal) {
                completedResponse = response;
                active.forEach(s -> s.active = false);
            }
            return true;
        }

        private synchronized void finishAll(TranslationResult response) {
            if (completedResponse != null) return;
            abandoned = true;
            List<SubscriberState> active = subscribers.stream().filter(s -> s.active).toList();
            deliveries.addLast(new Delivery(active, response));
            active.forEach(s -> s.active = false);
            completedResponse = response;
        }

        private void drain() {
            synchronized (this) {
                if (draining) return;
                draining = true;
            }
            while (true) {
                Delivery delivery;
                synchronized (this) {
                    delivery = deliveries.pollFirst();
                    if (delivery == null) {
                        draining = false;
                        return;
                    }
                }
                for (SubscriberState subscriber : delivery.subscribers()) {
                    subscriber.subscriber.accept(delivery.response());
                }
            }
        }

        private static final class SubscriberState {
            private PendingRequest owner;
            private final Subscriber subscriber;
            private boolean active = true;

            private final RequestPolicy policy;
            private SubscriberState(Subscriber subscriber, RequestPolicy policy) {
                this.subscriber = subscriber;
                this.policy = policy;
            }
        }

        private record Delivery(List<SubscriberState> subscribers, TranslationResult response) { }
    }
}
