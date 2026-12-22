package top.iencand.translex.client.shaft;

import java.util.function.BooleanSupplier;

import static top.iencand.translex.client.shaft.ShaftConfig.Feature.*;

/** One active gemstone shaft. Four counters are enough regardless of the number of drops. */
final class ShaftMining {
    private final String gem;
    private final long started;
    private final long[] count = new long[4];
    private int pristine;
    private long lastDrop;
    private long exit = -1;
    private long nextCheck;
    private int areaChecks;

    ShaftMining(String gem, long now) {
        this.gem = gem;
        started = lastDrop = now;
    }

    record Stats(String gem, int pristine, long rough, long flawed, long fine, long flawless,
                 double equivalent, String tier, long seconds, ShaftPrices.Quote quote) {
        long total() { return rough + flawed + fine + flawless; }
        double average() { return pristine == 0 ? 0 : (double) flawed / pristine; }
        double hourly() { return seconds > 0 ? 3600 * quote.coins() / seconds : 0; }
    }

    boolean collect(ShaftMessages.Drop drop, boolean sack, long now) {
        if (drop == null || !drop.gem().equals(gem)) return false;
        if (sack && drop.tier() == 1 || !sack && drop.tier() != 1) return false;
        if (!sack) pristine++;
        count[drop.tier()] += drop.amount();
        lastDrop = now;
        return true;
    }

    boolean leaving() { return exit >= 0; }
    String gem() { return gem; }

    void exitSignal(long now) {
        if (exit < 0) exit = now;
    }

    boolean ended(ShaftConfig cfg, long now, BooleanSupplier exitArea) {
        if (now - lastDrop >= 600_000 || now - started >= cfg.maxMinutes * 60_000L) return true;
        if (exit < 0) return false;
        if (!cfg.on(LOCATION) || now - exit >= 60_000) return true;
        if (now >= nextCheck) {
            nextCheck = now + 1000;
            areaChecks = exitArea.getAsBoolean() ? areaChecks + 1 : 0;
        }
        return areaChecks >= 3;
    }

    Stats snapshot(ShaftConfig cfg, long now, ShaftPrices prices) {
        long ratio = cfg.combineRatio;
        long wholeFine = (count[0] / ratio + count[1]) / ratio + count[2];
        double fine = (count[0] / (double) ratio + count[1]) / ratio + count[2];
        double equiv = "Fine".equals(cfg.equivalentTier) ? fine + count[3] * ratio : fine / ratio + count[3];
        long[] priced = "RAW".equals(cfg.profitMode) ? count : new long[]{0, 0, wholeFine, count[3]};
        return new Stats(gem, pristine, count[0], count[1], count[2], count[3], equiv,
                cfg.equivalentTier, Math.max(0L, now - started) / 1000, prices.value(gem, priced));
    }
}
