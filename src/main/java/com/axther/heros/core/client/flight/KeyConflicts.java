package com.axther.heros.core.client.flight;

import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Tells the player, once per world, when a flight key shares its key with another binding that also acts in game
 * (Iris's "Reload Shaders" defaults to R, the boost's key, so a boost would also reload the shaderpack). Both would
 * fire on the same press; the message names both so one can be rebound in Controls. It only reports: it never
 * rebinds anything or swallows another mod's key.
 */
final class KeyConflicts {
    private static boolean checked;

    private KeyConflicts() {}

    static void reset() {
        checked = false;
    }

    static void check(Minecraft mc, KeyMapping... ours) {
        if (checked || mc.player == null) return;
        checked = true;
        for (String line : conflicts(mc.options.keyMappings, ours)) {
            mc.player.displayClientMessage(Component.literal(line).withStyle(ChatFormatting.GOLD), false);
        }
    }

    static List<String> conflicts(KeyMapping[] all, KeyMapping... ours) {
        List<String> lines = new ArrayList<>();
        for (KeyMapping mine : ours) {
            if (mine.isUnbound()) continue;
            for (KeyMapping other : all) {
                if (other == mine || isOurs(other, ours) || other.isUnbound() || !other.same(mine)) continue;
                // two bindings that can never be active together (a GUI key and an in-game key) do not clash
                // (asked both ways: a universal key such as Iris's clashes with an in-game one, but not the reverse)
                if (!mine.getKeyConflictContext().conflicts(other.getKeyConflictContext())
                        && !other.getKeyConflictContext().conflicts(mine.getKeyConflictContext())) continue;
                if (!mine.getKeyModifier().equals(other.getKeyModifier())) continue;
                lines.add(Component.translatable("axthers_heros.flight.key_conflict", Component.translatable(mine.getName()),
                        mine.getTranslatedKeyMessage(), Component.translatable(other.getName())).getString());
            }
        }
        return lines;
    }

    private static boolean isOurs(KeyMapping k, KeyMapping[] ours) {
        for (KeyMapping o : ours) if (o == k) return true;
        return false;
    }
}
