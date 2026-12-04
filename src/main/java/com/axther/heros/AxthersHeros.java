package com.axther.heros;

import com.axther.heros.common.HeroGameTests;
import com.axther.heros.core.flight.FlightModule;
import com.axther.heros.core.fx.CoreParticles;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod(AxthersHeros.MODID)
public final class AxthersHeros {
    public static final String MODID = "axthers_heros";
    public static final Logger LOGGER = LogUtils.getLogger();

    public AxthersHeros(IEventBus modBus, ModContainer container) {
        CoreParticles.init(modBus);
        HeroGameTests.init(modBus);
        FlightModule.init(modBus, container);
        com.axther.heros.core.power.PowerModule.init(modBus, container);
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MODID, path);
    }
}
