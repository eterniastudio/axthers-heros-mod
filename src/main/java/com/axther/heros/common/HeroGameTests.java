package com.axther.heros.common;

import com.axther.heros.AxthersHeros;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Collects the mod's GameTests (registered in code) and hands them to the test framework. */
public final class HeroGameTests {
    private static final String BATCH = "hero_flight";
    private static final String STRUCTURE = AxthersHeros.MODID + ":flight_test";
    private static final List<TestFunction> TESTS = new ArrayList<>();

    private HeroGameTests() {}

    public static void init(IEventBus modBus) {
        modBus.addListener((RegisterGameTestsEvent event) -> event.register(HeroGameTests.class));
    }

    /** Registers a test; {@code name} may carry a {@code group/} prefix, which is dropped from the test's id. */
    public static void register(String name, int maxTicks, Consumer<GameTestHelper> test) {
        register(name, maxTicks, test, BATCH);
    }

    /** Registers a test in its own batch (batches run one after another, so a test that flips a global runs alone). */
    public static void register(String name, int maxTicks, Consumer<GameTestHelper> test, String batch) {
        String id = AxthersHeros.MODID + "." + name.substring(name.indexOf('/') + 1);
        TESTS.add(new TestFunction(batch, id, STRUCTURE, maxTicks, 0, true, test));
    }

    @GameTestGenerator
    public static List<TestFunction> tests() {
        return List.copyOf(TESTS);
    }
}
