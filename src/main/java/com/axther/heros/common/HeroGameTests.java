package com.axther.heros.common;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public final class HeroGameTests {
    private static final List<TestFunction> TESTS = new ArrayList<>();
    public static void register(String name, int maxTicks, Consumer<GameTestHelper> test) {
        TESTS.add(new TestFunction("hero_flight", "axthers_heros." + name.substring(name.indexOf('/') + 1),
                "axthers_heros:flight_test", maxTicks, 0, true, test));
    }
    public static void init(IEventBus bus) {
        bus.addListener((RegisterGameTestsEvent event) -> event.register(HeroGameTests.class));
    }
    @GameTestGenerator
    public static List<TestFunction> tests() { return List.copyOf(TESTS); }
}
