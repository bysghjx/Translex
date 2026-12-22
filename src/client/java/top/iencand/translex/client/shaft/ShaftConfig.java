package top.iencand.translex.client.shaft;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.EnumSet;
import java.util.Locale;
import java.util.regex.Pattern;

/** This module has no enabled-by-default actions, including on upgrades from standalone ShaftComm. */
public final class ShaftConfig {
    public enum Group { NOTICES, JOIN, ANNOUNCE, REPLIES, MINING }
    public enum Feature {
        NOTIFY(Group.NOTICES), GUILD(Group.NOTICES), PARTY(Group.NOTICES), COOP(Group.NOTICES), PRIVATE(Group.NOTICES),
        SKYHANNI(Group.NOTICES), SKYOCEAN(Group.NOTICES), KEYWORDS(Group.NOTICES),
        REQUEST(Group.JOIN), DIRECT_JOIN(Group.JOIN), CUSTOM_JOIN(Group.JOIN), ACCEPT_REQUEST(Group.JOIN),
        ACCEPT_TRUSTED(Group.JOIN), REQUEST_WARP(Group.JOIN),
        AUTO_ANNOUNCE(Group.ANNOUNCE), SEND_GUILD(Group.ANNOUNCE), SEND_PARTY(Group.ANNOUNCE),
        SEND_COOP(Group.ANNOUNCE), CUSTOM_MESSAGE(Group.ANNOUNCE), DISBAND(Group.ANNOUNCE),
        REPLIES(Group.REPLIES), TRUST_COMMANDS(Group.REPLIES), PARTY_COMMANDS(Group.REPLIES), PRIVATE_COMMANDS(Group.REPLIES),
        GUILD_COMMANDS(Group.REPLIES), INVITE(Group.REPLIES), PARTY_ALIAS(Group.REPLIES),
        AUTO_INVITE(Group.REPLIES), COORDS(Group.REPLIES), WARP(Group.REPLIES),
        TALLY(Group.MINING), SACKS(Group.MINING), LOCATION(Group.MINING), TALLY_HUD(Group.MINING),
        SUMMARY(Group.MINING), BAZAAR(Group.MINING);

        public final Group group;
        Feature(Group group) { this.group = group; }
    }

    private static final Gson JSON = new Gson();
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}§\\p{Cf}\\p{Zl}\\p{Zp}]");
    public boolean enabled;
    public EnumSet<Feature> features = EnumSet.noneOf(Feature.class);
    public int noticeSeconds = 15;
    public int maxNotices = 3;
    public int opacity = 85;
    public String types = "";
    public String keywords = "";
    public String trusted = "";
    public String joinCommand = "/msg {sender} !invite #{id}";
    public int joinDelayMs = 500;
    public int cooldownMs = 3000;
    public int acceptCooldownMs = 2000;
    public int warpDelayMs = 5000;
    public int announceCooldownMs = 5000;
    public String announcement = "Found {mineshaft_type} shaft! {corpses} #{id}";
    public String exitAreas = "Dwarven Base Camp";
    public String gems = "";
    public int maxMinutes = 17;
    public int refreshMinutes = 5;
    public int combineRatio = 80;
    public String profitMode = "FINE";
    public String equivalentTier = "Flawless";
    public String fallbackPrices = "";

    public boolean on(Feature f) { return enabled && features.contains(f); }
    public void select(Feature f, boolean state) {
        if (state) features.add(f);
        else features.remove(f);
    }
    public boolean trusts(String name) { return !trusted.isBlank() && contains(trusted, name); }
    static boolean contains(String csv, String value) {
        if (csv.isBlank()) return true;
        for (String part : csv.split("[,，]")) if (part.strip().equalsIgnoreCase(value)) return true;
        return false;
    }

    public JsonObject json() { return JSON.toJsonTree(this).getAsJsonObject(); }
    public ShaftConfig copy() { return JSON.fromJson(json(), ShaftConfig.class); }

    /** Keep wrong scalar types (notably the string "true") from silently enabling an action. */
    public static ShaftConfig read(JsonObject input) {
        JsonObject defaults = new ShaftConfig().json();
        for (var field : input.entrySet()) {
            String name = field.getKey();
            JsonElement value = field.getValue();
            JsonElement type = defaults.get(name);
            if (type == null) throw invalid(name);
            if (type.isJsonArray()) {
                if (!value.isJsonArray() || value.getAsJsonArray().size() > Feature.values().length) throw invalid(name);
                for (JsonElement element : value.getAsJsonArray()) {
                    if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) throw invalid(name);
                    Feature.valueOf(element.getAsString());
                }
            } else {
                if (!value.isJsonPrimitive()) throw invalid(name);
                var actual = value.getAsJsonPrimitive();
                var expected = type.getAsJsonPrimitive();
                if (expected.isBoolean() != actual.isBoolean() || expected.isString() != actual.isString()) throw invalid(name);
                if (expected.isNumber()) {
                    try { actual.getAsBigDecimal().intValueExact(); }
                    catch (ArithmeticException | NumberFormatException badNumber) { throw invalid(name); }
                }
            }
        }
        ShaftConfig result = JSON.fromJson(input, ShaftConfig.class);
        result.validate();
        return result;
    }

    public void validate() {
        if (features == null) throw invalid("features");
        JsonObject data = json();
        for (var field : ShaftField.ALL) {
            var value = data.get(field.id());
            if (value == null) throw invalid(field.id());
            if (field.numeric()) check(field.id(), value.getAsInt(), field.min(), field.max());
            else if (field.choices().isEmpty()) text(field.id(), value.getAsString(), field.max());
            else if (!field.choices().contains(value.getAsString())) throw invalid(field.id());
        }
        if (!trusted.isBlank()) for (String name : trusted.split("[,，]")) {
            if (!name.strip().matches("[A-Za-z0-9_]{1,16}")) throw invalid("trusted");
        }
        if (features.contains(Feature.CUSTOM_MESSAGE) && announcement.isBlank()) throw invalid("announcement");
        if (features.contains(Feature.CUSTOM_JOIN)
                && (!joinCommand.startsWith("/") || !joinCommand.contains("{sender}"))) throw invalid("joinCommand");
        if (!fallbackPrices.isBlank()) for (String pair : fallbackPrices.split("[,，]")) {
            String[] parts = pair.strip().toUpperCase(Locale.ROOT).split("=", -1);
            if (parts.length != 2 || !parts[0].matches("(ROUGH|FLAWED|FINE|FLAWLESS)_[A-Z]+")
                    || !parts[1].matches("[0-9]{1,10}(\\.[0-9]{1,4})?")) throw invalid("fallbackPrices");
        }
    }

    private static void text(String name, String value, int limit) {
        if (value == null || value.length() > limit || CONTROL.matcher(value).find()) throw invalid(name);
    }
    private static void check(String name, int value, int min, int max) {
        if (value < min || value > max) throw invalid(name);
    }
    public static final class InvalidField extends IllegalArgumentException {
        public final String field;
        private InvalidField(String field) {
            super("Invalid ShaftComm option " + field);
            this.field = field;
        }
    }
    private static InvalidField invalid(String name) { return new InvalidField(name); }
}
