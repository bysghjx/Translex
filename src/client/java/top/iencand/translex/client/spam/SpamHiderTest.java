package top.iencand.translex.client.spam;

import net.minecraft.network.chat.Component;
import top.iencand.translex.client.spam.SpamFilterData.Filter;
import top.iencand.translex.client.spam.SpamFilterData.FilterState;
import top.iencand.translex.client.spam.SpamFilterData.FilterType;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

public final class SpamHiderTest {
    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("translex-spam-test");
        var path = dir.resolve("filters.json");
        var filters = new SpamHider(path);
        var greeting = Component.literal("Please help-me");
        check(filters.checkMessage(greeting) == FilterState.NORMAL);
        Files.writeString(path, "[{\"state\":\"HIDDEN\",\"type\":\"CONTAINS\",\"patternString\":\"\"},"
                + "{\"state\":\"HIDDEN\",\"type\":\"CONTAINS\",\"patternString\":\"exact\"}]");
        filters.loadFilters();
        check(filters.getFilters().size() == 1);
        check(filters.checkMessage(greeting) == FilterState.NORMAL);
        filters.update(false, filters.getFilters());
        String good = Files.readString(path);
        check(!new SpamHider(path).isEnabled());
        for (String pattern : List.of("", "    ", "[")) {
            var rule = new Filter("test", FilterState.HIDDEN, pattern, FilterType.REGEX, false);
            check(!rule.matches("ordinary text"));
            try {
                filters.update(true, List.of(rule));
                throw new AssertionError("Invalid rule accepted");
            } catch (IllegalArgumentException expected) {
                check(!filters.isEnabled() && good.equals(Files.readString(path)));
            }
        }
        Files.delete(path);
        Files.createDirectory(path);
        try {
            filters.update(true, List.of());
            throw new AssertionError("Write failure not reported");
        } catch (IOException expected) {
            check(!filters.isEnabled() && filters.getFilters().size() == 1);
        }
        Files.delete(path);
        Files.delete(dir);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
