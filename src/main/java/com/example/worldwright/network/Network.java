package com.example.worldwright.network;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.client.ClientBorders;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Worldwright's packets. Only one so far: the cells around a player, for the border overlay. */
@EventBusSubscriber(modid = WorldwrightMod.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class Network {
    private Network() {}

    @SubscribeEvent
    static void register(RegisterPayloadHandlersEvent event) {
        // The lambda keeps the client class from loading until a packet arrives, which only happens on a client.
        event.registrar("1").playToClient(CellsPayload.TYPE, CellsPayload.CODEC,
                (payload, context) -> ClientBorders.receive(payload));
    }
}
