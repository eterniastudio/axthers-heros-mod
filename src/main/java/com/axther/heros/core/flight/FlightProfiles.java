package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.CoreNet;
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
 * The handling of each flight source ({@link FlightFeel}), loaded from {@code data/<namespace>/axthers_heros/flight_profiles/}
 * (the file's id is the source: {@code axthers_heros/flight_profiles/bat.json} in namespace {@code axthers_heros} is {@code axthers_heros:bat})
 * and sent to every client on login and on reload, because the client predicts with it. A source with no file flies
 * with {@link FlightFeel#DEFAULT}.
 */
public final class FlightProfiles extends SimpleJsonResourceReloadListener {
    public static final ResourceLocation ID = AxthersHeros.id("core/flight_profiles");
    /** At most this many sources are synced (a datapack cannot flood clients). */
    static final int MAX_SOURCES = 64;

    /** Server: what the data says. Client: what the server sent (empty until then: defaults). */
    private static volatile Map<ResourceLocation, FlightFeel> feels = Map.of();

    public FlightProfiles() {
        super(new com.google.gson.Gson(), "axthers_heros/flight_profiles");
    }

    public static void init() {
        NeoForge.EVENT_BUS.addListener(AddReloadListenerEvent.class, e -> e.addListener(new FlightProfiles()));
        NeoForge.EVENT_BUS.addListener(OnDatapackSyncEvent.class, e -> {
            Sync payload = new Sync(Map.copyOf(feels));
            e.getRelevantPlayers().forEach(p -> CoreNet.send(p, payload));
        });
    }

    @Override
    protected void apply(Map<ResourceLocation, com.google.gson.JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, FlightFeel> next = new HashMap<>();
        files.forEach((id, feel) -> {
            if (next.size() < MAX_SOURCES) FlightFeel.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, feel)
                    .resultOrPartial(error -> AxthersHeros.LOGGER.error("Flight profile {}: {}", id, error))
                    .ifPresent(value -> next.put(id, value));
        });
        feels = Map.copyOf(next);
        AxthersHeros.LOGGER.info("[flight] {} flight profiles loaded", next.size());
    }

    public static FlightFeel feel(ResourceLocation source) {
        return feels.getOrDefault(source, FlightFeel.DEFAULT);
    }

    /** Client: take what the server sent. */
    public static void accept(Map<ResourceLocation, FlightFeel> synced) {
        feels = Map.copyOf(synced);
    }

    /** Server to client: every source's handling. */
    public record Sync(Map<ResourceLocation, FlightFeel> feels) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(AxthersHeros.id("core/flight_profiles"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = ByteBufCodecs.<RegistryFriendlyByteBuf, ResourceLocation, FlightFeel, Map<ResourceLocation, FlightFeel>>map(
                HashMap::new, ResourceLocation.STREAM_CODEC, FlightFeel.STREAM_CODEC, MAX_SOURCES).map(Sync::new, Sync::feels);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }
}
