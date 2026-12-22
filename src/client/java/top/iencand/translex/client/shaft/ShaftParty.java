package top.iencand.translex.client.shaft;

import java.util.ArrayDeque;
import java.util.UUID;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.*;
import static top.iencand.translex.client.shaft.ShaftMessages.*;

/** All transitions run on the client thread. Dropping the session also drops its queued actions. */
final class ShaftParty {
    interface Output {
        void command(String command);
        void offer(String player, String ticket);
        String coordinates();
    }

    private record Pending(String target, long until) {
        boolean matches(String player, long now) {
            return until > now && target.equalsIgnoreCase(player);
        }
    }
    private record Task(long due, String command) {}
    private final ShaftConfig cfg;
    private final Output out;
    private final ArrayDeque<Task> actions = new ArrayDeque<>();
    private Pending requested, offered, accepted;
    private String ticket;
    private long nextJoin, nextReply, nextAccept, warpAt;

    ShaftParty(ShaftConfig cfg, Output out) {
        this.cfg = cfg;
        this.out = out;
    }

    boolean hasAction() { return cfg.on(REQUEST) || cfg.on(DIRECT_JOIN) || cfg.on(CUSTOM_JOIN); }

    boolean join(Channel source, Mine mine, long now) {
        if (!cfg.on(NOTIFY) || !source.listened(cfg) || !hasAction() || now < nextJoin
                || !actions.isEmpty()) return false;
        String sender = source.sender();
        if (cfg.on(REQUEST)) {
            String tag = mine.id().isEmpty() ? "" : " #" + mine.id();
            actions.add(new Task(now, "msg " + sender + " !invite" + tag));
        }
        if (cfg.on(DIRECT_JOIN)) {
            actions.add(new Task(now + (long) cfg.joinDelayMs * actions.size(), "p join " + sender));
        }
        if (cfg.on(CUSTOM_JOIN)) {
            String command = expand(cfg.joinCommand.substring(1), sender, source.name(), mine);
            if (valid(command)) actions.add(new Task(now + (long) cfg.joinDelayMs * actions.size(), command));
        }
        if (actions.isEmpty()) return false;
        warpAt = 0;
        requested = new Pending(sender, now + 60_000);
        accepted = null;
        nextJoin = now + cfg.cooldownMs;
        tick(now);
        return true;
    }

    void tick(long now) {
        if (!cfg.enabled) { clear(); return; }
        if (requested != null && now >= requested.until) {
            actions.clear();
            requested = null;
        }
        if (!actions.isEmpty() && now >= actions.peek().due) {
            Task action = actions.remove();
            if (now - action.due < 5_000 && cfg.on(NOTIFY)) out.command(action.command);
            else {
                actions.clear();
                requested = null;
            }
        }
        if (warpAt != 0 && now >= warpAt) {
            if (now - warpAt < 5_000 && cfg.on(REQUEST_WARP)) out.command("pc !warp");
            warpAt = 0;
        }
    }

    void system(String text, String self, long now) {
        String player = inviter(text, self);
        if (player != null && !self.equalsIgnoreCase(player)) {
            if (accepted != null && accepted.matches(player, now)) return;
            boolean matching = requested != null && requested.matches(player, now);
            if (now >= nextAccept && ((matching && cfg.on(ACCEPT_REQUEST))
                    || (cfg.on(ACCEPT_TRUSTED) && cfg.trusts(player)))) {
                nextAccept = now + cfg.acceptCooldownMs;
                accepted = new Pending(player, now + 60_000);
                actions.clear();
                out.command("p accept " + player);
                if (!matching) requested = null;
            }
            return;
        }
        if (text.contains("joined")) {
            String leader = partyJoined(text);
            if (leader != null) {
                warpAt = requested != null && requested.matches(leader, now) && cfg.on(REQUEST_WARP)
                        ? now + cfg.warpDelayMs : 0;
                requested = null;
                actions.clear();
            }
        }
        if (text.startsWith("You left the party") || text.startsWith("The party was disbanded")
                || text.startsWith("You have been kicked from the party") || text.contains("has disbanded the party")
                || text.startsWith("The party was transferred to")) clear();
    }

    void reply(Channel source, String sharedId, long now) {
        if (!source.replies(cfg) || now < nextReply) return;
        var command = command(source.body());
        if (command == null) return;
        String sender = source.sender();
        boolean party = "Party".equals(source.name());
        boolean direct = "From".equals(source.name());
        boolean trusted = !cfg.on(TRUST_COMMANDS) || cfg.trusts(sender);
        switch (command.name()) {
            case "invite", "inv", "party" -> {
                if (party || !cfg.on("party".equals(command.name()) ? PARTY_ALIAS : INVITE)) return;
                boolean matchingAnnouncement = sharedId != null && sharedId.equals(command.id());
                boolean automatic = cfg.on(AUTO_INVITE) || "party".equals(command.name());
                if (automatic && (trusted || (direct && matchingAnnouncement))) {
                    invite(sender);
                } else {
                    offered = new Pending(sender, now + 30_000);
                    ticket = UUID.randomUUID().toString();
                    out.offer(sender, ticket);
                }
            }
            case "coords", "co" -> {
                if (!cfg.on(COORDS) || !trusted || (!direct && !party)) return;
                out.command((party ? "pc " : "msg " + sender + " ") + out.coordinates());
            }
            case "warp", "w" -> {
                if (!cfg.on(WARP) || !party || !trusted) return;
                warpAt = 0;
                out.command("party warp");
            }
            default -> { return; }
        }
        nextReply = now + cfg.cooldownMs;
    }

    boolean confirm(String id, long now) {
        if (offered == null || now >= offered.until || !ticket.equals(id) || !cfg.on(REPLIES)) return false;
        invite(offered.target);
        return true;
    }

    private void invite(String player) {
        offered = null;
        ticket = null;
        out.command("p invite " + player);
    }

    void closeEntrance() {
        if (cfg.on(DISBAND)) out.command("p disband");
        clear();
    }

    void clear() {
        requested = offered = accepted = null;
        ticket = null;
        actions.clear();
        warpAt = 0;
    }

    static String expand(String template, String sender, String channel, Mine mine) {
        return template.replace("{sender}", sender).replace("{channel}", channel)
                .replace("{mineshaft_type}", mine.type()).replace("{corpses}", mine.corpses())
                .replace("{id}", mine.id()).strip();
    }

    static boolean valid(String command) {
        return !command.isBlank() && command.length() <= 240 && !command.startsWith("/")
                && command.indexOf('\n') < 0 && command.indexOf('\r') < 0 && command.indexOf('§') < 0;
    }
}
