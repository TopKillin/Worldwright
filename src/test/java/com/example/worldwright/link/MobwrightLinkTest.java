package com.example.worldwright.link;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MobwrightLinkTest {
    @Test
    void colorComesFromTheColoredPartOfAName() {
        // Mobwright turns "&cBandits" into an empty name with a red part.
        Component name = Component.empty().append(Component.literal("Bandits").withStyle(ChatFormatting.RED));
        assertEquals(ChatFormatting.RED.getColor(), MobwrightLink.firstColor(name).getValue());
        assertNull(MobwrightLink.firstColor(Component.literal("Plain")));
    }
}
