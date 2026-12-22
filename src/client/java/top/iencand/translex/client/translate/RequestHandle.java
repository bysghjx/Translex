package top.iencand.translex.client.translate;

/** A cancellation handle for one translation request or subscription. */
@FunctionalInterface
public interface RequestHandle {
    RequestHandle NONE = () -> false;

    /** Cancels this request once, returning whether this call caused cancellation. */
    boolean cancel();
}
