package top.iencand.translex.client.translate;

/** Local scheduling metadata. Never affects the cache, prompt or request sharing. */
public enum RequestPriority {
    MANUAL(0, true),
    CHAT(1, true),
    NPC(1, false),
    BOOK(2, true),
    VISIBLE(2, false),
    BACKGROUND(3, false);

    final int rank;
    final boolean manual;

    RequestPriority(int rank, boolean manual) {
        this.rank = rank;
        this.manual = manual;
    }

    public static RequestPriority higher(RequestPriority first, RequestPriority second) {
        if (first.manual != second.manual) return first.manual ? first : second;
        return first.rank <= second.rank ? first : second;
    }
}
