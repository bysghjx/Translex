package top.iencand.translex.client.shaft;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.*;

public final class ShaftSessionTest {
    private static final String ENTRY = "[SkyHanni] You entered a Ruby mineshaft!";
    private static final String OCEAN = "[SkyOcean] Mineshaft Entered | Ruby One | 2L, 1V";
    private static final String SHARE = "[ShaftComm] 挖到了 Ruby (Crystal) shaft [2L 1V]！按\"G\" 自动进组！ #aBc1234 ice123";
    private static final String GUILD_LINE = "§2Guild > §b[MVP++] Anna [Officer]: §f" + SHARE;
    private static final String INVITE_ME = "[MVP+] Anna has invited you to join their party!";
    private static final String CLOSED = "The mineshaft entrance has caved in!";
    private static final String DROP = "PRISTINE! You found ✧ Flawed Ruby Gemstone x80!";
    private static final String EXIT = "BYE! You got a +1,200 Glacite Powder bonus for leaving the Mineshaft!";
    private static final String JSON = """
            {"success":true,"products":{
              "ROUGH_RUBY_GEM":{"sell_summary":[{"sellPrice":10}],"quick_status":{"sellPrice":1.25}},
              "FINE_ONYX_GEM":{"quick_status":{"buyPrice":8}},
              "FINE_RUBY_GEM":{"quick_status":{"sellPrice":90}},
              "FLAWED_JADE_GEM":{"quick_status":{"sellPrice":-3}},
              "NON_GEM_ITEM":{"quick_status":{"sellPrice":50}}
            }}
            """;

    public static void main(String[] args) throws Exception {
        allOff();
        notices();
        actions();
        announcements();
        replies();
        mining();
        prices();
        reconfigure();
        rules();
        System.out.println("ShaftSessionTest passed");
    }

    private static ShaftConfig config(ShaftConfig.Feature... options) {
        var cfg = new ShaftConfig();
        cfg.enabled = true;
        cfg.features.addAll(Arrays.asList(options));
        return cfg;
    }

    private static final class Sink implements ShaftSession.Output {
        final List<String> sent = new ArrayList<>();
        final List<ShaftMining.Stats> summaries = new ArrayList<>();
        String ticket;
        boolean inArea;
        int checks;

        @Override public void command(String value) { sent.add(value); }
        @Override public void offer(String player, String id) { ticket = id; }
        @Override public void summary(ShaftMining.Stats stats) { summaries.add(stats); }
        @Override public boolean exitArea(String locations) { checks++; return inArea; }
        @Override public String coordinates() { return "x:-3 y:11 z:4"; }

        ShaftSession open(ShaftConfig cfg) {
            cfg.validate();
            return new ShaftSession(cfg, "Self", this, new ShaftPrices(cfg, () -> {
                throw new AssertionError("Unexpected network use");
            }));
        }

        void expect(String... commands) {
            check(sent.equals(List.of(commands)), "Expected " + List.of(commands) + ", got " + sent);
            sent.clear();
        }
    }

    private static void allOff() {
        var cfg = new ShaftConfig();
        check(!cfg.enabled && cfg.features.isEmpty(), "all options off");
        for (int mode = 0; mode < 3; mode++) {
            cfg.enabled = mode == 1;
            if (mode == 2) cfg.features.addAll(Arrays.asList(ShaftConfig.Feature.values()));
            var sink = new Sink();
            try (var s = sink.open(cfg)) {
                for (var text : List.of(GUILD_LINE, ENTRY, OCEAN, INVITE_ME, DROP, "From Anna: !invite", CLOSED)) {
                    s.message(text, false, 100);
                }
                s.tick(4000);
                check(!s.join(5000) && s.count() == 0 && s.stats(6000) == null && sink.ticket == null,
                        "inactive module did work");
                sink.expect();
            }
        }
    }

    private static void notices() {
        var cfg = config(NOTIFY, GUILD, PRIVATE, COOP, PARTY, SKYHANNI, SKYOCEAN, KEYWORDS, AUTO_ANNOUNCE, SEND_GUILD);
        check("2L 1V".equals(ShaftMessages.local("[SkyOcean] Mineshaft Entered | Ruby One | Lapis x2, 1 Vanguard", cfg)
                .corpses()), "named corpse counts");
        cfg.keywords = "mineshaft found";
        cfg.maxNotices = 3;
        var sink = new Sink();
        try (var s = sink.open(cfg)) {
            s.message("Guild > Self: " + SHARE, false, 1);
            s.message("Guild > Evil: [SkyHanni] You entered a    mineshaft!", false, 2);
            s.message("<Troll> " + ENTRY, false, 3);
            s.message("Guild > Alice: " + ENTRY, true, 4);
            check(s.count() == 0, "reject self, forged lines and overlays");
            s.message(GUILD_LINE, false, 100);
            s.message("Party > [VIP] Anna ⚒: " + SHARE, false, 200);
            check(s.count() == 1 && s.selected().mine().type().equals("Ruby Crystal")
                    && s.selected().mine().corpses().equals("2L 1V"), "merge identical cross-channel shares");
            s.message("Co-op > [VIP] Leo: " + OCEAN, false, 300);
            s.message("From [MVP+] Jane: " + ENTRY, false, 400);
            s.tick(3000);
            sink.expect(); // quoted entries cannot announce
            check(s.count() == 3 && !s.join(3100) && s.count() == 3, "viewing alone does not join");
            s.scroll(-1, 3200);
            check(s.selected().from().sender().equals("Anna"), "wrap selection");
            s.message("Guild > Ben: Jade mineshaft found", false, 4000);
            check(s.count() == 3 && s.selected().mine().type().equals("Jade"), "bounded custom notifications");
            s.tick(19000);
            check(s.count() == 0 && !s.join(19001), "expired notice cannot execute");
        }
    }

    private static void actions() {
        var cfg = config(GUILD, NOTIFY, REQUEST, DIRECT_JOIN, ACCEPT_REQUEST, REQUEST_WARP);
        var sink = new Sink();
        try (var s = sink.open(cfg)) {
            s.message(GUILD_LINE, false, 1);
            check(s.join(100), "join request");
            sink.expect("msg Anna !invite #aBc1234");
            s.message("Guild > Ben: " + INVITE_ME, false, 200);
            s.message("Ben has invited you to join their party!", false, 300);
            s.tick(599);
            sink.expect();
            s.tick(600);
            sink.expect("p join Anna");
            s.message("----------\n" + INVITE_ME + "\nYou have 60 seconds to accept.\n----------", false, 700);
            s.message(INVITE_ME, false, 3000);
            s.tick(6000);
            sink.expect("p accept Anna"); // no warp until the server confirms the join
            s.message("You have joined [VIP] Anna's party!", false, 6200);
            s.tick(11199);
            sink.expect();
            s.tick(11200);
            sink.expect("pc !warp");
        }
        try (var s = sink.open(cfg)) {
            s.message(GUILD_LINE, false, 1);
            s.join(1);
            s.message(INVITE_ME, false, 61_000);
            s.tick(62_000);
            sink.expect("msg Anna !invite #aBc1234");
        }
        cfg = config(NOTIFY, GUILD, CUSTOM_JOIN);
        cfg.joinCommand = "/msg {sender} {channel} {mineshaft_type} {id}";
        try (var s = sink.open(cfg)) {
            s.message(GUILD_LINE, false, 1);
            check(s.join(100), "custom action");
            sink.expect("msg Anna Guild Ruby Crystal aBc1234");
        }
        cfg = config(ACCEPT_TRUSTED);
        cfg.trusted = "anne, ANNA";
        try (var s = sink.open(cfg)) {
            s.message("Anna invited Ben to the party!", false, 1);
            s.message("From Eve: " + INVITE_ME, false, 1);
            s.message("[VIP] Anna invited [MVP+] Self to the party!", false, 2);
            s.message(INVITE_ME, false, 3);
            sink.expect("p accept Anna");
        }
    }

    private static void announcements() {
        var cfg = config(SKYHANNI, SKYOCEAN, AUTO_ANNOUNCE, SEND_GUILD, SEND_PARTY, SEND_COOP,
                REPLIES, PRIVATE_COMMANDS, INVITE, AUTO_INVITE, DISBAND);
        var sink = new Sink();
        try (var s = sink.open(cfg)) {
            s.message(CLOSED, false, 10);
            s.message(ENTRY, false, 100);
            s.message(OCEAN, false, 300);
            s.tick(2099);
            sink.expect();
            s.tick(2100);
            String share = sink.sent.getFirst().substring(3);
            var mine = ShaftMessages.shared(share, cfg);
            check(mine != null && "Ruby 1".equals(mine.type()) && "2L 1V".equals(mine.corpses()),
                    "combined message readable by peers");
            s.tick(2600);
            s.tick(3100);
            s.tick(3600);
            sink.expect("gc " + share, "pc " + share, "cc " + share);
            s.message("From Anna: !invite #" + mine.id() + "_old123", false, 4000);
            s.message("Anna joined the party.", false, 4100);
            s.message("Guild > Troll: " + CLOSED, false, 4200);
            sink.expect("p invite Anna");
            s.message(CLOSED, false, 4300);
            s.message(CLOSED, false, 4400);
            sink.expect("p disband");
        }
        cfg.features.add(CUSTOM_MESSAGE);
        cfg.announcement = "Found {mineshaft_type} {corpses}";
        cfg.types = "Ruby";
        var session = sink.open(cfg);
        session.message("[SkyHanni] You entered a Jade mineshaft!", false, 100);
        session.tick(2100);
        sink.expect();
        session.message(OCEAN, false, 5000);
        session.tick(7000);
        sink.expect("gc Found Ruby 1 2L 1V");
        session.close();
        session.tick(7500);
        session.message(OCEAN, false, 9000);
        sink.expect();
    }

    private static void replies() {
        var cfg = config(REPLIES, TRUST_COMMANDS, PRIVATE_COMMANDS, PARTY_COMMANDS, GUILD_COMMANDS,
                INVITE, PARTY_ALIAS, COORDS, WARP, AUTO_INVITE);
        cfg.trusted = "Anna";
        var sink = new Sink();
        try (var s = sink.open(cfg)) {
            s.message("From Eve: !coords", false, 1);
            s.message("Guild > Anna: !coords", false, 2);
            s.message("Party > Eve: !w", false, 3);
            s.message("From Anna: !invite /p disband", false, 4);
            s.message("From Eve: !invite #unknown", false, 5);
            sink.expect();
            check(sink.ticket != null && !s.confirm("old", 500), "untrusted requester needs click");
            check(s.confirm(sink.ticket, 1000) && !s.confirm(sink.ticket, 1001), "single use ticket");
            s.message("Party > Anna: !warp", false, 2000); // cooldown
            s.message("Party > Anna: !warp", false, 3100);
            s.message("From Anna: !co", false, 6200);
            s.message("From Anna: !party", false, 9300);
            sink.expect("p invite Eve", "party warp", "msg Anna x:-3 y:11 z:4", "p invite Anna");
            s.message("From Eve: !invite", false, 13000);
            check(!s.confirm(sink.ticket, 44000), "expired tickets never run");
        }
        cfg = config(REPLIES, PRIVATE_COMMANDS, PARTY_COMMANDS, INVITE, PARTY_ALIAS, AUTO_INVITE, COORDS, WARP);
        try (var s = sink.open(cfg)) {
            s.message("From Eve: !invite", false, 1);
            s.message("From Eve: !party", false, 3100);
            s.message("From Eve: !coords", false, 6200);
            s.message("Party > Eve: !w", false, 9300);
            sink.expect("p invite Eve", "p invite Eve", "msg Eve x:-3 y:11 z:4", "party warp");
        }
    }

    private static void mining() {
        var cfg = config(SKYHANNI, SKYOCEAN, TALLY, SACKS, SUMMARY, LOCATION);
        cfg.fallbackPrices = "FINE_RUBY=100,FLAWLESS_RUBY=8000";
        cfg.equivalentTier = "Fine";
        var sink = new Sink();
        try (var s = sink.open(cfg)) {
            s.message(DROP, false, 1);
            check(s.stats(10) == null, "no lazy sessions");
            s.message(ENTRY, false, 100);
            s.message(DROP, true, 300);
            s.message(OCEAN, false, 600);
            s.message(DROP.replace("Ruby", "Jade"), false, 800);
            s.message("Party > Ben: " + DROP, false, 900);
            s.sackHover("+6,400 Rough Ruby Gemstone (Mining)\n+80 Flawed Ruby Gemstone (Mining)\n"
                    + "+3 Fine Ruby Gemstone (Mining)\n+1 Flawless Ruby Gemstone (Mining)\n-7 Fine Ruby Gemstone (Sacks)", 1000);
            var st = s.stats(1100);
            check(st.pristine() == 1 && st.rough() == 6400 && st.flawed() == 80 && st.fine() == 3
                    && st.flawless() == 1 && st.equivalent() == 85 && st.average() == 80
                    && st.quote().coins() == 8500 && st.quote().local(), "four tier tally: " + st);
            check(sink.summaries.isEmpty(), "two mods, one session");
            s.message(EXIT, false, 2000);
            sink.inArea = true;
            s.tick(2000);
            s.tick(2001);
            s.tick(3000);
            check(sink.summaries.isEmpty(), "location needs three separate seconds");
            s.tick(4000);
            check(sink.summaries.size() == 1 && sink.checks == 3 && s.stats(4000) == null, "settle without HUD");
            s.message(ENTRY, false, 7000);
            s.message("You froze to death!", false, 8000);
            sink.inArea = false;
            s.tick(68000);
            check(sink.summaries.size() == 2, "exit timeout");
            s.message(ENTRY, false, 70000);
            s.tick(670000);
            check(sink.summaries.size() == 3, "idle timeout");
            s.message(ENTRY, false, 680000);
            s.message("[SkyHanni] You entered a Vanguard mineshaft!", false, 690000);
            check(sink.summaries.size() == 4 && s.stats(690000) == null, "ore shaft ends gemstone tally");
        }
    }

    private static void reconfigure() {
        var cfg = config(SKYHANNI, TALLY, LOCATION, SUMMARY, AUTO_ANNOUNCE, SEND_PARTY);
        var sink = new Sink();
        var changed = cfg.copy();
        changed.opacity = 60;
        var first = sink.open(cfg);
        first.message(ENTRY, false, 100);
        first.message(DROP, false, 200);
        try (var second = sink.open(changed)) {
            first.transferTallyTo(second);
            first.close();
            first.tick(2100);
            second.tick(2100);
            sink.expect();
            check(second.stats(2200).flawed() == 80, "changing HUD keeps counters, cancels pending actions");
            second.message(EXIT, false, 2400);
            second.worldChanged(2500);
            second.worldChanged(2600);
            check(sink.summaries.size() == 1, "a world switch confirms the exit once");
        }
    }

    private static void rules() throws Exception {
        var dir = java.nio.file.Files.createTempDirectory("shaft-rules-");
        var path = dir.resolve("shaftcomm-spam-rules.json");
        try {
            check(ShaftCommands.export(dir).equals(path), "separate export path");
            String data = java.nio.file.Files.readString(path);
            var rules = com.google.gson.JsonParser.parseString(data).getAsJsonObject();
            check(!rules.get("enabled").getAsBoolean() && rules.getAsJsonArray("filters").size() == 5,
                    "disabled export");
            try {
                ShaftCommands.export(dir);
                throw new AssertionError("export overwrote an existing file");
            } catch (java.nio.file.FileAlreadyExistsException expected) {
                check(data.equals(java.nio.file.Files.readString(path)), "previous file remains intact");
            }
        } finally {
            java.nio.file.Files.deleteIfExists(path);
            java.nio.file.Files.deleteIfExists(dir);
        }
    }

    private static void prices() throws Exception {
        var map = ShaftPrices.parse(JSON);
        check(map.size() == 2 && map.get("ROUGH_RUBY") == 1.25 && map.get("FINE_RUBY") == 90,
                "prices bound to quick_status of exact product");
        check(ShaftPrices.parse(JSON.replace("true", "false")).isEmpty(), "failed feed");
        var clock = new java.util.concurrent.atomic.AtomicLong(0);
        var cache = new ShaftPrices.Book();
        var live = config(TALLY, BAZAAR);
        live.fallbackPrices = "FINE_RUBY=40";
        var requests = new AtomicInteger();
        ShaftPrices.Fetcher fetch = () -> { requests.incrementAndGet(); return JSON; };
        try (var first = new ShaftPrices(live, cache, fetch, clock::get)) {
            first.refresh();
            awaitLive(first);
            check(first.value("Ruby", new long[]{0, 0, 1, 0}).coins() == 90, "live price wins");
        }
        try (var next = new ShaftPrices(live, cache, fetch, clock::get)) {
            clock.set(299999);
            next.refresh();
            check(next.live() && requests.get() == 1, "another world reuses only fresh public prices");
            live.features.remove(BAZAAR);
            check(!next.live() && next.value("Ruby", new long[]{0, 0, 1, 0}).coins() == 40,
                    "disabling immediately switches to manual prices");
            live.features.add(BAZAAR);
            clock.set(300000);
            check(!next.live() && next.value("Ruby", new long[]{0, 0, 1, 0}).local(),
                    "expired quotes never reported as live");
            next.refresh();
            awaitLive(next);
            check(requests.get() == 2, "renew once at expiration");
        }
        var cfg = config(TALLY);
        var calls = new AtomicInteger();
        var start = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        try (var prices = new ShaftPrices(cfg, () -> {
            calls.incrementAndGet();
            start.countDown();
            try { Thread.sleep(20_000); } finally { stopped.countDown(); }
            return JSON;
        })) {
            prices.refresh();
            check(calls.get() == 0 && !prices.value("Ruby", new long[]{0, 0, 1, 0}).known(), "no implicit prices");
            cfg.features.add(BAZAAR);
            prices.refresh();
            check(start.await(3, TimeUnit.SECONDS), "opt-in price request started");
            for (int i = 0; i < 100; i++) prices.refresh();
            check(calls.get() == 1, "only one in-flight refresh");
        }
        check(stopped.await(3, TimeUnit.SECONDS), "opt-out cancels in-flight work");
    }

    private static void awaitLive(ShaftPrices prices) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!prices.live() && System.nanoTime() < end) Thread.sleep(2);
        check(prices.live(), "test feed did not publish");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
