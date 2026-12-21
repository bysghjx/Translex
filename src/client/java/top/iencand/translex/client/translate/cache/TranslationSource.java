package top.iencand.translex.client.translate.cache;

/** Persistent translation namespaces. Identical text from different sources never shares a key. */
public enum TranslationSource {
    ITEM_LINE("item.line"), ITEM_PARAGRAPH("item.paragraph"), ENTITY_NAME("entity.name"),
    BOSSBAR_TITLE("bossbar.title"), SCREEN_TEXT("screen.text"), BOOK_PAGE("book.page"),
    RAVENGARD_TOOLTIP("ravengard.tooltip"), RAVENGARD_DIALOGUE("ravengard.dialogue"),
    NPC_DIALOGUE("npc.dialogue");

    private final String namespace;

    TranslationSource(String namespace) { this.namespace = namespace; }

    public String namespace() { return namespace; }
}
