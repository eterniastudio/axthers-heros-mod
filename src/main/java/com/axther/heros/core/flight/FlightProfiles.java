package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.CoreNet;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;

import java.util.HashMap;
import java.util.Map;

/**
 * Each flight source's handling ({@link FlightFeel}), loaded from {@code data/<namespace>/axthers_heros/flight_profiles/}
 * where the file id is the source id ({@code axthers_heros:bat} reads {@code .../flight_profiles/bat.json}). Sent to every
 * client on login and reload because the client predicts with it. A source with no file flies with
 * {@link FlightFeel#DEFAULT}.
 */
public final class FlightProfiles extends SimpleJsonResourceReloadListener {
    public static final ResourceLocation ID = AxthersHeros.id("core/flight_profiles");
    /** Cap on synced sources, so a datapack cannot flood clients. */
    static final int MAX_SOURCES = 64;
    private static final String DIRECTORY = "axthers_heros/flight_profiles";

    /** Server: what the data says. Client: what the server sent (empty, so defaults, until then). */
    private static volatile Map<ResourceLocation, FlightFeel> feels = Map.of();

    public FlightProfiles() {
        super(new Gson(), DIRECTORY);
    }

    public static void init() {
        NeoForge.EVENT_BUS.addListener((AddReloadListenerEvent e) -> e.addListener(new FlightProfiles()));
        NeoForge.EVENT_BUS.addListener((OnDatapackSyncEvent e) -> {
            Sync payload = new Sync(feels);
            e.getRelevantPlayers().forEach(p -> CoreNet.send(p, payload));
        });
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, FlightFeel> loaded = new HashMap<>();
        files.forEach((id, json) -> {
            if (loaded.size() >= MAX_SOURCES) {
                AxthersHeros.LOGGER.warn("Flight profile {} skipped: more than {} profiles", id, MAX_SOURCES);
                return;
            }
            FlightFeel.CODEC.parse(JsonOps.INSTANCE, json)
                    .resultOrPartial(error -> AxthersHeros.LOGGER.error("Flight profile {}: {}", id, error))
                    .ifPresent(feel -> loaded.put(id, feel));
        });
        feels = Map.copyOf(loaded);
        AxthersHeros.LOGGER.info("Loaded {} flight profiles", loaded.size());
    }

    public static FlightFeel feel(ResourceLocation source) {
        return feels.getOrDefault(source, FlightFeel.DEFAULT);
    }

    /** Client: adopt what the server sent. */
    public static void accept(Map<ResourceLocation, FlightFeel> synced) {
        feels = Map.copyOf(synced);
    }

    /** Server to client: every source's handling. */
    public record Sync(Map<ResourceLocation, FlightFeel> feels) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(ID);
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = ByteBufCodecs.<RegistryFriendlyByteBuf, ResourceLocation, FlightFeel, Map<ResourceLocation, FlightFeel>>map(
                HashMap::new, ResourceLocation.STREAM_CODEC, FlightFeel.STREAM_CODEC, MAX_SOURCES).map(Sync::new, Sync::feels);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }
}
