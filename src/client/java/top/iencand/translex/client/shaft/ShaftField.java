package top.iencand.translex.client.shaft;

import top.iencand.translex.client.shaft.ShaftConfig.Group;

import java.util.List;

/** Common ordering and field limits for the native form, WebUI and persistent settings. */
public record ShaftField(String id, Group group, int min, int max, List<String> choices) {
    public boolean numeric() { return min >= 0; }
    public static final List<ShaftField> ALL = List.of(
            new ShaftField("types", Group.NOTICES, -1, 768, List.of()),
            new ShaftField("keywords", Group.NOTICES, -1, 256, List.of()),
            new ShaftField("noticeSeconds", Group.NOTICES, 3, 120, List.of()),
            new ShaftField("maxNotices", Group.NOTICES, 1, 8, List.of()),
            new ShaftField("opacity", Group.NOTICES, 20, 100, List.of()),
            new ShaftField("trusted", Group.JOIN, -1, 512, List.of()),
            new ShaftField("joinCommand", Group.JOIN, -1, 180, List.of()),
            new ShaftField("joinDelayMs", Group.JOIN, 0, 10000, List.of()),
            new ShaftField("cooldownMs", Group.JOIN, 1000, 60000, List.of()),
            new ShaftField("acceptCooldownMs", Group.JOIN, 1000, 60000, List.of()),
            new ShaftField("warpDelayMs", Group.JOIN, 1000, 30000, List.of()),
            new ShaftField("announcement", Group.ANNOUNCE, -1, 180, List.of()),
            new ShaftField("announceCooldownMs", Group.ANNOUNCE, 3000, 120000, List.of()),
            new ShaftField("gems", Group.MINING, -1, 256, List.of()),
            new ShaftField("exitAreas", Group.MINING, -1, 256, List.of()),
            new ShaftField("maxMinutes", Group.MINING, 1, 180, List.of()),
            new ShaftField("refreshMinutes", Group.MINING, 1, 60, List.of()),
            new ShaftField("combineRatio", Group.MINING, 2, 1000, List.of()),
            new ShaftField("profitMode", Group.MINING, -1, 0, List.of("FINE", "RAW")),
            new ShaftField("equivalentTier", Group.MINING, -1, 0, List.of("Fine", "Flawless")),
            new ShaftField("fallbackPrices", Group.MINING, -1, 2048, List.of())
    );
}
