package top.iencand.translex.client.translate;

/** Aggregation categories only. No request text, endpoint or identity is stored in diagnostics. */
public record RequestUsage(Source source, int rows, boolean supplement) {
    public enum Source {
        CHAT, SAY, ITEM, NPC, BOOK, SCREEN, BOSSBAR, ENTITY, TOOLTIP, OTHER;

        public static Source pipeline(String prefix) {
            return switch (prefix) {
                case "TL_CHAT" -> CHAT;
                case "TL_ITEM" -> ITEM;
                case "TL_NPC" -> NPC;
                case "TL_BOOK" -> BOOK;
                case "TL_SCREEN" -> SCREEN;
                case "TL_BOSS" -> BOSSBAR;
                case "TL_ENTITY" -> ENTITY;
                case "TL_RAVENGARD_TOOLTIP" -> TOOLTIP;
                default -> OTHER;
            };
        }

        public boolean budgeted() { return this == BOSSBAR || this == ENTITY || this == TOOLTIP; }
    }

    public static final RequestUsage DIRECT = new RequestUsage(Source.OTHER, 1, false);
    public static final RequestUsage SAY = new RequestUsage(Source.SAY, 1, false);

    public RequestUsage withRows(int count) {
        return rows == count ? this : new RequestUsage(source, count, supplement);
    }
}
