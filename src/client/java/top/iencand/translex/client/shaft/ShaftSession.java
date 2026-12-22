package top.iencand.translex.client.shaft;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.*;
import static top.iencand.translex.client.shaft.ShaftMessages.*;

/** Per-world state, owned by the client thread. The only external side effects go through Output and prices. */
final class ShaftSession implements AutoCloseable {
    interface Output extends ShaftParty.Output {
        void summary(ShaftMining.Stats stats);
        boolean exitArea(String locations);
    }

    record Notice(Channel from, Mine mine, long until) {}
    private static final String[] SEND = {"gc ", "pc ", "cc "};
    private static final ShaftConfig.Feature[] CHANNELS = {SEND_GUILD, SEND_PARTY, SEND_COOP};
    private final ShaftConfig cfg;
    private final String self;
    private final Output out;
    private final ShaftPrices prices;
    private final ShaftParty party;
    private final List<Notice> notices = new ArrayList<>(8);
    private int selected;
    private Mine current;
    private long entered, announceAt, lastShareUntil, nextAnnounce;
    private int channelIndex;
    private String announcement;
    private ShaftMining mining;
    private boolean closed;

    ShaftSession(ShaftConfig cfg, String self, Output out, ShaftPrices prices) {
        this.cfg = cfg;
        this.self = self;
        this.out = out;
        this.prices = prices;
        this.party = new ShaftParty(cfg, out);
    }

    /** A preferences edit can keep the current tally, but never inherits commands or confirmations. */
    void transferTallyTo(ShaftSession next) {
        if (next == null || mining == null || !next.cfg.on(TALLY)
                || !ShaftConfig.contains(next.cfg.gems, mining.gem())) return;
        next.mining = mining;
        next.current = current;
        next.entered = entered;
        mining = null;
    }

    void worldChanged(long now) {
        if (mining != null && mining.leaving()) settle(now);
    }

    void message(String raw, boolean overlay, long now) {
        if (closed || !cfg.enabled || cfg.features.isEmpty()) return;
        String text = clean(raw);
        if (text.isEmpty()) return;
        if (mining != null && cfg.on(TALLY) && text.startsWith("PRISTINE!")) {
            collect(pristine(text), false, now);
            return;
        }
        if (overlay) return;
        Channel channel = channel(text);
        if (channel != null) {
            if (self.equalsIgnoreCase(channel.sender())) return;
            if (cfg.on(NOTIFY) && channel.listened(cfg)) {
                Mine mine = shared(channel.body(), cfg);
                if (mine != null && mine.allowed(cfg)) add(channel, mine, now);
            }
            if (channel.body().startsWith("!") && channel.replies(cfg)) {
                String sharedId = current != null && now < lastShareUntil ? current.id() : null;
                party.reply(channel, sharedId, now);
            }
            return;
        }
        if (text.startsWith("[")) localEntry(text, now);
        if (current != null && ShaftMessages.closed(text)) {
            party.closeEntrance();
            current = null;
            stopSharing();
            return;
        }
        if (exited(text)) {
            if (mining != null) {
                if (cfg.on(LOCATION)) mining.exitSignal(now);
                else settle(now);
            }
            current = null;
            stopSharing();
            party.clear();
            return;
        }
        party.system(text, self, now);
    }

    /** SkyHanni/SkyOcean may insert local messages directly into the HUD, bypassing Fabric game events. */
    void localEntry(String text, long now) {
        if (closed || !cfg.enabled) return;
        Mine mine = local(text, cfg);
        if (mine == null) return;
        if (current != null && current.base().equals(mine.base()) && now - entered < 3000) {
            current = current.combine(mine);
            return;
        }
        settle(now);
        stopSharing();
        party.clear();
        entered = now;
        String id = UUID.randomUUID().toString().substring(0, 7);
        current = new Mine(mine.type(), mine.corpses(), id);
        if (cfg.on(AUTO_ANNOUNCE) && (cfg.on(SEND_GUILD) || cfg.on(SEND_PARTY) || cfg.on(SEND_COOP))) {
            announceAt = now + 2000;
        }
        String gem = mine.gem();
        if (cfg.on(TALLY) && gem != null && ShaftConfig.contains(cfg.gems, gem)) mining = new ShaftMining(gem, now);
    }

    boolean tracking() { return mining != null; }

    boolean wantsSacks() { return !closed && cfg.on(TALLY) && cfg.on(SACKS) && mining != null; }

    void sackHover(String hover, long now) {
        if (!wantsSacks()) return;
        for (Drop drop : sacks(hover)) collect(drop, true, now);
    }

    private void collect(Drop drop, boolean sack, long now) {
        if (mining.collect(drop, sack, now) && cfg.on(BAZAAR)) prices.refresh();
    }

    private void add(Channel source, Mine mine, long now) {
        prune(now);
        for (int i = 0; i < notices.size(); i++) {
            var existing = notices.get(i);
            if (!existing.from.sender().equalsIgnoreCase(source.sender())) continue;
            var other = existing.mine;
            if (mine.id().isEmpty() ? !other.type().equals(mine.type()) : !other.id().equals(mine.id())) continue;
            notices.set(i, new Notice(source, other.combine(mine), existing.until));
            return;
        }
        if (notices.size() >= cfg.maxNotices) notices.removeLast();
        notices.addFirst(new Notice(source, mine, now + cfg.noticeSeconds * 1000L));
        selected = 0;
    }

    private void prune(long now) {
        for (int i = notices.size() - 1; i >= 0; i--) {
            if (now < notices.get(i).until) continue;
            notices.remove(i);
            if (i < selected) selected--;
        }
        selected = Math.clamp(selected, 0, Math.max(0, notices.size() - 1));
    }

    void scroll(int direction, long now) {
        prune(now);
        if (!notices.isEmpty()) selected = Math.floorMod(selected + direction, notices.size());
    }

    boolean join(long now) {
        prune(now);
        var notice = selected();
        if (closed || notice == null || !party.join(notice.from, notice.mine, now)) return false;
        notices.remove(selected);
        prune(now);
        return true;
    }

    boolean confirm(String ticket, long now) { return !closed && party.confirm(ticket, now); }

    void tick(long now) {
        if (closed || !cfg.enabled) return;
        if (!notices.isEmpty()) prune(now);
        party.tick(now);
        if (announceAt > 0 && now >= announceAt) sendAnnouncement(now);
        if (mining != null && mining.ended(cfg, now, () -> out.exitArea(cfg.exitAreas))) settle(now);
        if (current != null && now - entered >= cfg.maxMinutes * 60_000L) {
            current = null;
            stopSharing();
            party.clear();
        }
    }

    private void sendAnnouncement(long now) {
        if (current == null || !cfg.on(AUTO_ANNOUNCE) || !current.allowed(cfg) || now - announceAt > 5000) {
            stopSharing();
            return;
        }
        if (announcement == null) {
            if (now < nextAnnounce) { stopSharing(); return; }
            String corpse = current.corpses().isBlank() ? "" : " [" + current.corpses() + "]";
            announcement = cfg.on(CUSTOM_MESSAGE)
                    ? ShaftParty.expand(cfg.announcement, self, "", current)
                    : "[ShaftComm] 挖到了 " + current.type().replace(" Crystal", " (Crystal)") + " shaft"
                        + corpse + "！ #" + current.id();
            if (!ShaftParty.valid(announcement)) { stopSharing(); return; }
            nextAnnounce = now + cfg.announceCooldownMs;
        }
        while (channelIndex < CHANNELS.length) {
            int index = channelIndex++;
            if (!cfg.on(CHANNELS[index])) continue;
            out.command(SEND[index] + announcement);
            lastShareUntil = now + 60_000;
            announceAt = now + 500;
            return;
        }
        announceAt = 0;
    }

    private void stopSharing() {
        announcement = null;
        announceAt = lastShareUntil = 0;
        channelIndex = 0;
    }

    private void settle(long now) {
        if (mining != null && cfg.on(SUMMARY)) out.summary(mining.snapshot(cfg, now, prices));
        mining = null;
    }

    int count() { return notices.size(); }
    int selectedIndex() { return selected; }
    boolean actionable() { return party.hasAction(); }
    Notice selected() { return notices.isEmpty() ? null : notices.get(selected); }
    ShaftMining.Stats stats(long now) { return mining == null ? null : mining.snapshot(cfg, now, prices); }
    boolean live() { return prices.live(); }
    List<String> priceRows() {
        if (!cfg.on(TALLY)) return List.of();
        var lines = new ArrayList<String>();
        for (String gem : GEMS) {
            var line = new StringBuilder(gem);
            for (int i = 0; i < TIERS.size(); i++) {
                long[] quantities = new long[4];
                quantities[i] = 1;
                var quote = prices.value(gem, quantities);
                if (quote.known()) line.append(" · ").append(TIERS.get(i)).append(" ")
                        .append(String.format(java.util.Locale.ROOT, "%,.2f", quote.coins()));
            }
            if (line.length() > gem.length()) lines.add(line.toString());
        }
        return lines;
    }

    @Override public void close() {
        closed = true;
        party.clear();
        stopSharing();
        notices.clear();
        mining = null;
        current = null;
        prices.close();
    }
}
