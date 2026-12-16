package com.example.worldwright.territory;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.anchor.AnchorTier;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.*;

/** The influence pass on its own, without a running game. Cells are 4 × 4 chunks = 64 blocks. */
class InfluencePassTest {
    private static final int ASHEN = 0, NORTH = 1;
    private static final ToIntFunction<String> INDEX = id -> Map.of("ashen", ASHEN, "north", NORTH).getOrDefault(id, -1);
    private static final SimRules RULES = SimRules.DEFAULTS;

    /** The middle of cell (x, z). */
    private static BlockPos inCell(int x, int z) {
        return new BlockPos(x * 64 + 32, 64, z * 64 + 32);
    }

    private static void passes(TerritoryData data, int count) {
        for (int i = 0; i < count; i++) InfluencePass.run(data, INDEX, 0, RULES);
    }

    @Test
    void projectionFallsOffWithDistanceAndState() {
        Anchor fort = new Anchor("f", BlockPos.ZERO, "Fort", "ashen", AnchorTier.FORTRESS, 60, false);
        assertEquals(60, InfluencePass.projected(fort, 0), 0.001);
        assertEquals(30, InfluencePass.projected(fort, 3), 0.001);
        assertEquals(10, InfluencePass.projected(fort, 5), 0.001, "the edge of the radius still gets a little");
        assertEquals(0, InfluencePass.projected(fort, 6));
        fort.setState(AnchorState.RAIDED, Anchor.NONE);
        assertEquals(30, InfluencePass.projected(fort, 0), 0.001);
        fort.setState(AnchorState.RUINED, Anchor.NONE);
        assertEquals(0, InfluencePass.projected(fort, 0));
    }

    @Test
    void anchorsOfOneFactionDontAddUp() {
        TerritoryData data = new TerritoryData();
        data.addAnchor(inCell(0, 0), "Camp A", "ashen", AnchorTier.CAMP, 40, false);
        data.addAnchor(inCell(0, 0).east(), "Camp B", "ashen", AnchorTier.CAMP, 40, false);
        data.addAnchor(inCell(0, 0).west(), "Camp C", "ashen", AnchorTier.CAMP, 40, false);
        passes(data, 1);
        assertEquals(40 - RULES.decayPerPass(), data.cell(CellPos.pack(0, 0)).influence(ASHEN), 0.001);
        assertEquals(20 - RULES.decayPerPass(), data.cell(CellPos.pack(1, 1)).influence(ASHEN), 0.001);
        assertNull(data.cell(CellPos.pack(2, 0)), "a camp reaches one cell");
    }

    @Test
    void controlRules() {
        TerritoryData data = new TerritoryData();
        long pos = CellPos.pack(0, 0);

        data.setInfluence(pos, ASHEN, 30);
        assertEquals(new InfluencePass.Control(ASHEN, false), InfluencePass.resolve(data.cell(pos), RULES), "alone above the threshold");

        data.setInfluence(pos, NORTH, 20);
        assertEquals(new InfluencePass.Control(Cell.NOBODY, true), InfluencePass.resolve(data.cell(pos), RULES),
                "a rival closer than the margin makes it contested");

        data.setControl(pos, ASHEN, false);
        assertEquals(new InfluencePass.Control(ASHEN, true), InfluencePass.resolve(data.cell(pos), RULES),
                "the last owner keeps it on paper while contested");

        data.setInfluence(pos, NORTH, 0);
        data.setInfluence(pos, ASHEN, 22);
        assertEquals(new InfluencePass.Control(ASHEN, false), InfluencePass.resolve(data.cell(pos), RULES),
                "an owner keeps its cell between 20 and 25");
        data.setControl(pos, Cell.NOBODY, false);
        assertEquals(new InfluencePass.Control(Cell.NOBODY, false), InfluencePass.resolve(data.cell(pos), RULES),
                "but 22 is not enough to take a cell");

        data.setControl(pos, ASHEN, false);
        data.setInfluence(pos, ASHEN, 19.5f);
        assertEquals(new InfluencePass.Control(Cell.NOBODY, false), InfluencePass.resolve(data.cell(pos), RULES),
                "below 20 the owner loses it");

        data.setInfluence(pos, ASHEN, 24);
        data.setInfluence(pos, NORTH, 40);
        assertEquals(new InfluencePass.Control(NORTH, false), InfluencePass.resolve(data.cell(pos), RULES),
                "a rival far enough ahead takes it");
    }

    /** The "done when" of build step 2: two territories with a contested strip between them. */
    @Test
    void twoFortressesMeetInAContestedStrip() {
        TerritoryData data = new TerritoryData();
        data.addAnchor(inCell(0, 0), "Fort Ash", "ashen", AnchorTier.FORTRESS, 100, false);
        data.addAnchor(inCell(8, 0), "Fort North", "north", AnchorTier.FORTRESS, 100, false);
        List<InfluencePass.ControlChange> changes = InfluencePass.run(data, INDEX, 0, RULES);
        assertFalse(changes.isEmpty());

        for (int x = -4; x <= 3; x++) assertEquals(ASHEN, data.cell(CellPos.pack(x, 0)).controller(), "x = " + x);
        for (int x = 5; x <= 12; x++) assertEquals(NORTH, data.cell(CellPos.pack(x, 0)).controller(), "x = " + x);
        for (int z = -4; z <= 4; z++) { // at z = ±5 both are at the edge of their radius: too weak to claim
            Cell middle = data.cell(CellPos.pack(4, z));
            assertTrue(middle.contested(), "z = " + z);
            assertEquals(Cell.NOBODY, middle.controller());
        }
        assertNull(data.cell(CellPos.pack(-6, 0)), "nothing past the radius");

        passes(data, 10);
        assertEquals(ASHEN, data.cell(CellPos.pack(3, 0)).controller(), "borders stay put while both anchors stand");
        assertTrue(data.cell(CellPos.pack(4, 0)).contested());
    }

    @Test
    void landFadesWhenItsAnchorIsGone() {
        TerritoryData data = new TerritoryData();
        Anchor camp = data.addAnchor(inCell(0, 0), "Camp", "ashen", AnchorTier.CAMP, 40, false);
        passes(data, 1);
        long pos = CellPos.pack(0, 0);
        assertEquals(ASHEN, data.cell(pos).controller());

        data.removeAnchor(camp);
        // 39.5 fades by 0.5 a pass: it drops below 20 on pass 40, and reaches 0 on pass 79.
        passes(data, 39);
        assertEquals(ASHEN, data.cell(pos).controller(), "held at 20.0");
        passes(data, 1);
        assertEquals(Cell.NOBODY, data.cell(pos).controller(), "lost at 19.5");
        passes(data, 39);
        assertNull(data.cell(pos), "faded away and dropped");
    }

    @Test
    void anchorsGrowAndRecover() {
        TerritoryData data = new TerritoryData();
        Anchor outpost = data.addAnchor(inCell(0, 0), "Outpost", "ashen", AnchorTier.OUTPOST, 10, false);
        int perDay = Math.round(RULES.passesPerDay());
        for (int i = 0; i < perDay; i++) InfluencePass.run(data, INDEX, 0, RULES);
        assertEquals(10 + AnchorTier.OUTPOST.gainPerDay, outpost.strength(), 0.01, "one in-game day of growth");

        data.setState(outpost, AnchorState.RAIDED, 5000);
        InfluencePass.run(data, INDEX, 4999, RULES);
        assertEquals(AnchorState.RAIDED, outpost.state());
        float raided = outpost.strength();
        InfluencePass.run(data, INDEX, 5000, RULES);
        assertEquals(AnchorState.ACTIVE, outpost.state(), "back to active when its time is up");
        assertTrue(outpost.strength() > raided, "and growing again");

        for (int i = 0; i < 100 * perDay; i++) InfluencePass.run(data, INDEX, 6000, RULES);
        assertEquals(AnchorTier.OUTPOST.maxStrength, outpost.strength(), "capped by its tier");
    }

    @Test
    void ruinsAndUnknownFactionsProjectNothing() {
        TerritoryData data = new TerritoryData();
        data.addAnchor(inCell(0, 0), "Ruin", null, AnchorTier.VILLAGE, 0, false);
        data.addAnchor(inCell(20, 0), "Ghost", "nobody", AnchorTier.VILLAGE, 50, false);
        passes(data, 3);
        assertTrue(data.cells().isEmpty());
    }
}
