package com.example.worldwright.expansion;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FactionSettingsTest {
    @Test
    void readsBiomesAndTemper() {
        List<String> problems = new ArrayList<>();
        FactionSettings settings = FactionSettings.parse("""
                {"biomes": {"likes": ["minecraft:desert", "#minecraft:is_savanna"], "avoids": ["#minecraft:is_ocean"]},
                 "temper": "cautious"}""", problems);
        assertEquals(List.of(), problems);
        assertEquals(List.of("minecraft:desert", "#minecraft:is_savanna"), settings.likes());
        assertEquals(List.of("#minecraft:is_ocean"), settings.avoids());
        assertEquals(Temper.CAUTIOUS, settings.temper());
    }

    @Test
    void everyKeyIsOptional() {
        List<String> problems = new ArrayList<>();
        assertEquals(FactionSettings.DEFAULT, FactionSettings.parse("{}", problems));
        assertEquals(List.of(), problems);
    }

    @Test
    void problemsAreReportedAndTheRestIsKept() {
        List<String> problems = new ArrayList<>();
        FactionSettings settings = FactionSettings.parse("""
                {"biomes": {"likes": ["minecraft:desert", "Not A Biome!", "#"]}, "temper": "grumpy"}""", problems);
        assertEquals(3, problems.size(), problems.toString());
        assertEquals(List.of("minecraft:desert"), settings.likes());
        assertEquals(Temper.STEADY, settings.temper());

        problems.clear();
        assertEquals(FactionSettings.DEFAULT, FactionSettings.parse("not json {", problems));
        assertEquals(1, problems.size());
    }

    @Test
    void structuresNameATemplatePerTier() {
        List<String> problems = new ArrayList<>();
        FactionSettings settings = FactionSettings.parse("""
                {"structures": {"camp": "mypack:beast_camp", "palace": "mypack:x", "village": "Not An Id!"}}
                """, problems);
        assertEquals(java.util.Map.of(com.example.worldwright.anchor.AnchorTier.CAMP,
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("mypack", "beast_camp")), settings.structures());
        assertEquals(2, problems.size(), problems.toString());
        assertTrue(FactionSettings.parse("{}", problems).structures().isEmpty());
    }
}
