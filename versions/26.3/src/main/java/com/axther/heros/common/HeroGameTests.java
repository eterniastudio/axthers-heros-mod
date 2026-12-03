package com.axther.heros.common;

import com.axther.heros.AxthersHeros;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Register the flight regression tests with Minecraft's GameTest server. */
public final class HeroGameTests {
    private static final DeferredRegister<Consumer<GameTestHelper>> FUNCTIONS =
            DeferredRegister.create(Registries.TEST_FUNCTION, AxthersHeros.MODID);
    private static final List<Entry> TESTS = new ArrayList<>();

    private record Entry(Identifier id, int maxTicks) {}

    private HeroGameTests() {}

    public static void register(String name, int maxTicks, Consumer<GameTestHelper> test) {
        FUNCTIONS.register(name, () -> test);
        TESTS.add(new Entry(AxthersHeros.id(name), maxTicks));
    }

    public static void init(IEventBus modBus) {
        FUNCTIONS.register(modBus);
        modBus.addListener(HeroGameTests::onRegister);
    }

    private static void onRegister(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(AxthersHeros.id("default"));
        for (Entry e : TESTS) {
            TestData<Holder<TestEnvironmentDefinition<?>>> data = new TestData<>(environment,
                    net.minecraft.world.level.Level.OVERWORLD, Identifier.withDefaultNamespace("empty"),
                    e.maxTicks(), 0, true, net.minecraft.world.level.block.Rotation.NONE, false, 1, 1, false, 16);
            event.registerTest(e.id(), new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, e.id()), data));
        }
    }
}
