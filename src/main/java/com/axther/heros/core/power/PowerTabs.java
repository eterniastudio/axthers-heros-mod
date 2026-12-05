package com.axther.heros.core.power;

import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The wheel's two pages and where each power sits on them, shared by the client's wheel and the GameTests. Membership
 * comes from {@link Power#ultimate}; the enum is never reordered (its order is on the wire). Angles are screen angles in
 * radians, 0 to the right and growing clockwise (screen y points down), so 12 o'clock is -pi/2.
 *
 * <ul>
 *   <li>{@link Tab#POWERS}: three wide wedges, Telekinesis at 12 o'clock, Ember clockwise of it, Frost counterclockwise.</li>
 *   <li>{@link Tab#ULTIMATES}: ten equal sectors from 12 o'clock clockwise, in enum order.</li>
 * </ul>
 */
public final class PowerTabs {
    private PowerTabs() {}

    public enum Tab {
        POWERS("powers"), ULTIMATES("ultimates");

        public final String id;

        Tab(String id) {
            this.id = id;
        }

        public Tab other() {
            return this == POWERS ? ULTIMATES : POWERS;
        }

        public static Tab byId(@Nullable String id) {
            return "ultimates".equals(id) ? ULTIMATES : POWERS;
        }
    }

    private static final double TOP = -Math.PI / 2;
    /** A pointer must cross this far into a neighbouring wedge before the hover moves (no chatter on a boundary). */
    public static final double HYSTERESIS = 0.07;

    public static Tab of(Power p) {
        return p.ultimate ? Tab.ULTIMATES : Tab.POWERS;
    }

    /** The powers on a page, in the order their slots are numbered. */
    public static List<Power> members(Tab tab) {
        List<Power> out = new ArrayList<>();
        for (Power p : Power.values()) if (of(p) == tab) out.add(p);
        return out;
    }

    /** The slot of {@code p} on its own page. */
    public static int slot(Power p) {
        return members(of(p)).indexOf(p);
    }

    /**
     * The screen angle of slot {@code i}'s middle. Powers: grip at the top, the next clockwise, the last counterclockwise
     * (which for three slots is simply equal thirds from the top). Ultimates: equal tenths from the top, clockwise.
     */
    public static double angle(Tab tab, int i) {
        int n = members(tab).size();
        return TOP + i * Math.PI * 2 / n;
    }

    /** Half the angular width of a slot. */
    public static double half(Tab tab) {
        return Math.PI / members(tab).size();
    }

    /** The slot under a pointer at screen angle {@code a}, keeping {@code current} while the pointer is within its band. */
    public static int slotAt(Tab tab, double a, int current) {
        int n = members(tab).size();
        if (current >= 0 && current < n) {
            double d = Math.abs(Mth.wrapDegrees(Math.toDegrees(a - angle(tab, current))));
            if (Math.toRadians(d) <= half(tab) + HYSTERESIS) return current;
        }
        double rel = a - TOP + half(tab);
        return Math.floorMod((int) Math.floor(rel / (Math.PI * 2 / n)), n);
    }

    /** The next power on {@code p}'s own page (a quick tap of the wheel key). */
    public static Power next(Power p) {
        List<Power> page = members(of(p));
        return page.get((page.indexOf(p) + 1) % page.size());
    }

    /** The slot {@code steps} away on a page, wrapping. */
    public static int step(Tab tab, int from, int steps) {
        int n = members(tab).size();
        return Math.floorMod((from < 0 ? 0 : from) + steps, n);
    }

    /** A power by its saved id (its stable name), or null for an unknown one. */
    public static @Nullable Power byId(@Nullable String id) {
        if (id == null || id.isBlank()) return null;
        String want = id.trim().toLowerCase(Locale.ROOT);
        for (Power p : Power.values()) if (p.id.equals(want) || p.name().toLowerCase(Locale.ROOT).equals(want)) return p;
        return null;
    }

    /**
     * What the cast key uses this session: the equipped power if the server allows it, else the page favourite or the
     * first regular power (the saved choice itself is never overwritten). Null when the server allows no power at all.
     */
    public static @Nullable Power usable(Power equipped, @Nullable Power favoritePower, boolean enabled, boolean ultimates) {
        if (!enabled) return null;
        if (!equipped.ultimate || ultimates) return equipped;
        return favoritePower != null && !favoritePower.ultimate ? favoritePower : Power.TELEKINESIS;
    }
}
