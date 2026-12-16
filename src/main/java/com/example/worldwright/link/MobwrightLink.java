package com.example.worldwright.link;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Sieges;
import com.example.worldwright.api.AnchorStateChangedEvent;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Territories;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Worldwright's side of Mobwright, used only if Mobwright is installed:
 * <ul>
 *     <li>Mobwright's factions become Worldwright factions with the same id (source "mobwright"), with their enemies.
 *     Mobwright stays the owner of who they are and whom they fight; Worldwright owns their land.</li>
 *     <li>Mobwright mobs and NPCs count as attackers and defenders when an anchor's area is held ({@link Sieges}).</li>
 *     <li>Pledging to a Mobwright faction needs friendly standing with it.</li>
 *     <li>Capturing or razing a Mobwright faction's anchor costs reputation with it; defending one earns some.</li>
 * </ul>
 * Like Mobwright's own link to MagicSpells, this finds Mobwright's code by name while the game runs, so neither mod
 * needs the other to build or run. If Mobwright renames something used here, the link turns itself off and says so.
 */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class MobwrightLink {
    private static final String PACKAGE = "com.example.mobwright.";
    /** Factions are imported again this often, so edits to Mobwright's files show up after its reload. */
    private static final int SYNC_TICKS = 1200;
    /** Causes in the chronicle for what this link does. */
    public static final String CAUSE = "mobwright";

    @Nullable private static final MobwrightLink INSTANCE = connect();

    private final Method factions;      // Mobs.factions(): Map<String, Faction>
    private final Method factionOf;     // Factions.of(Entity): Faction
    private final Method areEnemies;    // Factions.areEnemies(Faction, Faction)
    private final Method standing;      // Factions.standing(Player, Faction): Standing
    private final Method change;        // Factions.change(ServerPlayer, Faction, int)
    private final Method id;            // Faction.id()
    private final Method name;          // Faction.name(): Component

    /** Mobwright ids Worldwright can't use, so the warning shows once each. */
    private final Set<String> skipped = new HashSet<>();

    private MobwrightLink() throws ReflectiveOperationException {
        Class<?> mobs = Class.forName(PACKAGE + "mob.Mobs");
        Class<?> factionsClass = Class.forName(PACKAGE + "faction.Factions");
        Class<?> faction = Class.forName(PACKAGE + "faction.Faction");
        factions = mobs.getMethod("factions");
        factionOf = factionsClass.getMethod("of", Entity.class);
        areEnemies = factionsClass.getMethod("areEnemies", faction, faction);
        standing = factionsClass.getMethod("standing", Player.class, faction);
        change = factionsClass.getMethod("change", ServerPlayer.class, faction, int.class);
        id = faction.getMethod("id");
        name = faction.getMethod("name");
    }

    @Nullable
    private static MobwrightLink connect() {
        if (!ModList.get().isLoaded("mobwright")) return null;
        try {
            MobwrightLink link = new MobwrightLink();
            WorldwrightMod.LOGGER.info("Found Mobwright: its factions hold land, and its mobs and NPCs take part in sieges");
            return link;
        } catch (ReflectiveOperationException | LinkageError e) {
            WorldwrightMod.LOGGER.error("Mobwright is installed, but this version doesn't work with Worldwright's link", e);
            return null;
        }
    }

    public static boolean isAvailable() { return INSTANCE != null; }

    // ------------------------------------------------------------------ factions

    /**
     * Makes every Mobwright faction a Worldwright faction, and copies enemies across. Doesn't remove anything:
     * a faction gone from Mobwright's files keeps its land in Worldwright until it falls.
     *
     * @return how many factions were new
     */
    public static int importFactions(MinecraftServer server) {
        if (INSTANCE == null || !importOn()) return 0;
        Map<?, ?> all = INSTANCE.all();
        if (all == null) return 0;
        FactionRegistry registry = FactionRegistry.get(server);
        int added = 0;
        for (Object mob : all.values()) {
            String factionId = (String) INSTANCE.callOn(mob, INSTANCE.id);
            if (factionId == null || !FactionRegistry.ID.matcher(factionId).matches()) {
                if (factionId != null && INSTANCE.skipped.add(factionId))
                    WorldwrightMod.LOGGER.warn("Mobwright faction '{}' can't hold land: Worldwright ids use only a-z, 0-9 and _", factionId);
                continue;
            }
            Component display = (Component) INSTANCE.callOn(mob, INSTANCE.name);
            String displayName = display == null ? factionId : display.getString();
            Faction faction = registry.get(factionId);
            if (faction == null) {
                faction = Territories.createFaction(server, factionId, displayName, CAUSE);
                added++;
            } else if (!faction.name().equals(displayName)) {
                registry.rename(faction, displayName);
            }
            // Mobwright's name colors ("&cBandits") are on a part of the name, so take the first color in it.
            TextColor color = display == null ? null : firstColor(display);
            if (color != null && faction.color() != color.getValue()) registry.setColor(faction, color.getValue());
            if (faction.source() != Faction.Source.MOBWRIGHT) registry.setSource(faction, Faction.Source.MOBWRIGHT);
        }
        // Enemies, now that every faction exists. Only adds: rivalries set by command stay.
        for (Object one : all.values()) {
            for (Object other : all.values()) {
                if (one == other || !Boolean.TRUE.equals(INSTANCE.callStatic(INSTANCE.areEnemies, one, other))) continue;
                Faction a = registry.get((String) INSTANCE.callOn(one, INSTANCE.id));
                Faction b = registry.get((String) INSTANCE.callOn(other, INSTANCE.id));
                if (a != null && b != null && !a.isEnemyOf(b)) registry.setEnemies(a, b, true);
            }
        }
        return added;
    }

    @Nullable
    static TextColor firstColor(Component name) {
        return name.visit((style, text) -> text.isEmpty() || style.getColor() == null
                ? Optional.<TextColor>empty() : Optional.of(style.getColor()), Style.EMPTY).orElse(null);
    }

    /** The Worldwright faction of a Mobwright mob or NPC, or null for any other entity. */
    @Nullable
    public static Faction factionOf(Entity entity, FactionRegistry registry) {
        if (INSTANCE == null) return null;
        Object mob = INSTANCE.callStatic(INSTANCE.factionOf, entity);
        return mob == null ? null : registry.get((String) INSTANCE.callOn(mob, INSTANCE.id));
    }

    /**
     * "HOSTILE", "NEUTRAL" or "FRIENDLY": what a Mobwright faction thinks of a player. Null if Mobwright isn't
     * linked or the faction isn't one of Mobwright's.
     */
    @Nullable
    public static String standing(Player player, Faction faction) {
        Object mob = INSTANCE == null || faction.source() != Faction.Source.MOBWRIGHT ? null : INSTANCE.find(faction.id());
        Object result = mob == null ? null : INSTANCE.callStatic(INSTANCE.standing, player, mob);
        return result == null ? null : result.toString();
    }

    /** Changes a player's reputation with a Mobwright faction, and tells them. Does nothing for other factions. */
    public static void changeReputation(ServerPlayer player, Faction faction, int amount) {
        if (INSTANCE == null || amount == 0 || faction.source() != Faction.Source.MOBWRIGHT) return;
        Object mob = INSTANCE.find(faction.id());
        if (mob != null) INSTANCE.callStatic(INSTANCE.change, player, mob, amount);
    }

    // ------------------------------------------------------------------ events

    @SubscribeEvent
    static void started(ServerStartedEvent event) {
        int added = importFactions(event.getServer());
        if (added > 0) WorldwrightMod.LOGGER.info("Imported {} faction(s) from Mobwright", added);
    }

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        if (INSTANCE != null && event.getServer().overworld() != null && event.getServer().getTickCount() % SYNC_TICKS == 0)
            importFactions(event.getServer());
    }

    /** Capturing or razing a Mobwright faction's anchor costs the player reputation with it. */
    @SubscribeEvent
    static void anchorChanged(AnchorStateChangedEvent event) {
        if (INSTANCE == null || event.from() == null || !event.cause().startsWith("player:")) return;
        int amount = switch (event.type()) {
            case Chronicle.CAPTURE -> reputation(WorldwrightConfig.CAPTURE_REPUTATION);
            case Chronicle.RAZE -> reputation(WorldwrightConfig.RAZE_REPUTATION);
            default -> 0;
        };
        Faction victim = FactionRegistry.get(event.level().getServer()).get(event.from());
        ServerPlayer player = player(event.level().getServer(), event.cause());
        if (victim != null && player != null) changeReputation(player, victim, amount);
    }

    public static int reputation(ModConfigSpec.IntValue value) {
        if (!WorldwrightConfig.SPEC.isLoaded()) return value.getDefault();
        return value.get();
    }

    private static boolean importOn() {
        return !WorldwrightConfig.SPEC.isLoaded() || WorldwrightConfig.IMPORT_MOBWRIGHT_FACTIONS.get();
    }

    @Nullable
    private static ServerPlayer player(MinecraftServer server, String cause) {
        try {
            return server.getPlayerList().getPlayer(UUID.fromString(cause.substring("player:".length())));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ reflection

    @Nullable
    private Map<?, ?> all() {
        return (Map<?, ?>) callStatic(factions);
    }

    @Nullable
    private Object find(String factionId) {
        Map<?, ?> all = all();
        return all == null ? null : all.get(factionId);
    }

    /** Calls one of Mobwright's static methods. Null if it fails, which is logged. */
    @Nullable
    private Object callStatic(Method method, Object... args) {
        return invoke(method, null, args);
    }

    /** Calls a method on one of Mobwright's objects, like {@code faction.id()}. */
    @Nullable
    private Object callOn(Object target, Method method) {
        return invoke(method, target);
    }

    @Nullable
    private Object invoke(Method method, @Nullable Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException | InvocationTargetException e) {
            WorldwrightMod.LOGGER.error("Mobwright link: calling {} failed", method.getName(), e);
            return null;
        }
    }
}
