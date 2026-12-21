package top.iencand.translex.client.translate.book;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 与 Minecraft 无关的书本页面计划模型，供管线和回归测试共享。
 */
public record BookPagePlan(List<Page> pages) {

    public BookPagePlan {
        pages = pages == null ? List.of() : List.copyOf(pages);
    }

    public static BookPagePlan from(List<String> sourcePages) {
        List<Page> result = new ArrayList<>();
        if (sourcePages != null) {
            for (int i = 0; i < sourcePages.size(); i++) {
                String text = sourcePages.get(i);
                result.add(new Page(i, text == null ? "" : text));
            }
        }
        return new BookPagePlan(result);
    }

    /**
     * 构造带上下文前缀的缓存键。相同页内容可以跨页复用，不同上下文不会串缓存。
     */
    public static String cacheKey(String contextFingerprint, String normalizedTemplate) {
        return "book:" + Objects.requireNonNullElse(contextFingerprint, "")
                + ":" + Objects.requireNonNullElse(normalizedTemplate, "");
    }

    /**
     * 用同样数量的结果生成页面文本，避免 AI 少返回一页导致页面错位。
     */
    public List<String> withTranslatedPages(List<String> translatedPages) {
        if (translatedPages == null || translatedPages.size() != pages.size()) {
            throw new IllegalArgumentException("translated page count must match source page count");
        }
        List<String> result = new ArrayList<>(pages.size());
        for (int i = 0; i < pages.size(); i++) {
            String translated = translatedPages.get(i);
            result.add(translated == null ? pages.get(i).text() : translated);
        }
        return List.copyOf(result);
    }

    public record Page(int index, String text) {
        public Page {
            text = text == null ? "" : text;
        }

        public boolean isBlank() {
            return text.isBlank();
        }
    }
}
