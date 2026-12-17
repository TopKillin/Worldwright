package com.example.worldwright.link;

import com.example.worldwright.WorldwrightConfig;
import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Sieges;
import com.example.worldwright.api.AnchorStateChangedEvent;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.Territories;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Worldwright's side of Mobwright, used only if Mobwright is installed:
 * <ul>
 *     <li>Mobwright's factions become Worldwright factions with the same id (source "mobwright"), with their enemies.
 *     Mobwright stays the owner of who they are and whom they fight; Worldwright owns their land.</li>
 *     <li>Mobwright mobs and NPCs count as attackers and defenders when an anchor's area is held ({@link Sieges}).</li>
 *     <li>Pledging to a Mobwright faction needs friendly standing with it.</li>
 *     <li>Capturing or razing a Mobwright faction's anchor costs reputation with it; defending one earns some.</li>
 *     <li>The director spawns Mobwright mobs and NPCs for their factions, and asks Mobwright to hold back its own
 *     hostile spawns in owned land.</li>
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
    private final Method mobDefinitions; // Mobs.definitions(): Map<String, MobDefinition>
    private final Method npcDefinitions; // Mobs.npcs(): Map<String, NpcDefinition>
    private final Method mobFaction;    // MobDefinition.faction(): String
    private final Method npcFaction;    // NpcDefinition.faction(): String
    private final Method npcRole;       // NpcDefinition.role(): Role
    private final Method spawnAny;      // Mobs.spawnAny(ServerLevel, String, Vec3, float): Mob
    private final Method placeNpc;      // NpcEntity.place(ServerLevel, NpcDefinition, Vec3, float): NpcEntity
    private final Method baseOf;        // Mobs.baseOf(String): EntityType
    /** SpawnGuards.add(BiPredicate): only in Mobwright versions that have it. */
    @Nullable private final Method addGuard;
    /** NpcEntity.setHome(BlockPos): only in Mobwright versions that have it. */
    @Nullable private final Method setNpcHome;
    /** MobDefinition.rank() and NpcDefinition.rank(): only in Mobwright versions that have them. */
    @Nullable private final Method mobRank;
    @Nullable private final Method npcRank;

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
        Class<?> mobDefinition = Class.forName(PACKAGE + "mob.MobDefinition");
        Class<?> npcDefinition = Class.forName(PACKAGE + "npc.NpcDefinition");
        mobDefinitions = mobs.getMethod("definitions");
        npcDefinitions = mobs.getMethod("npcs");
        mobFaction = mobDefinition.getMethod("faction");
        npcFaction = npcDefinition.getMethod("faction");
        npcRole = npcDefinition.getMethod("role");
        spawnAny = mobs.getMethod("spawnAny", ServerLevel.class, String.class, Vec3.class, float.class);
        placeNpc = Class.forName(PACKAGE + "npc.NpcEntity").getMethod("place", ServerLevel.class, npcDefinition, Vec3.class, float.class);
        baseOf = mobs.getMethod("baseOf", String.class);
        Method guard;
        try {
            guard = Class.forName(PACKAGE + "spawning.SpawnGuards").getMethod("add", BiPredicate.class);
        } catch (ReflectiveOperationException e) {
            guard = null;
        }
        addGuard = guard;
        Method home;
        try {
            home = Class.forName(PACKAGE + "npc.NpcEntity").getMethod("setHome", BlockPos.class);
        } catch (ReflectiveOperationException e) {
            home = null;
        }
        setNpcHome = home;
        mobRank = optional(mobDefinition, "rank");
        npcRank = optional(npcDefinition, "rank");
    }

    @Nullable
    private static Method optional(Class<?> type, String name) {
        try {
            return type.getMethod(name);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    /** The rank in a Mobwright definition, 1 to 5. 1 if this Mobwright has no ranks. */
    private int rankOf(Object definition, @Nullable Method method) {
        return method != null && callOn(definition, method) instanceof Integer rank ? Math.max(1, Math.min(5, rank)) : 1;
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

    // ------------------------------------------------------------------ mobs and NPCs, for the director

    /**
     * One of Mobwright's mobs or NPCs that belongs to a faction.
     *
     * @param role an NPC's role ("guard", "trader", "worker", "follower"), or null for none and for mobs
     * @param rank 1 (a foot soldier) to 5 (the leader), from its Mobwright file
     */
    public record Member(String id, String faction, boolean npc, @Nullable String role, int rank) {}

    /** Every Mobwright mob and NPC that belongs to a faction. Empty without Mobwright. */
    public static List<Member> members() {
        List<Member> members = new ArrayList<>();
        if (INSTANCE == null) return members;
        if (INSTANCE.callStatic(INSTANCE.mobDefinitions) instanceof Map<?, ?> mobs) {
            for (Map.Entry<?, ?> entry : mobs.entrySet()) {
                if (INSTANCE.callOn(entry.getValue(), INSTANCE.mobFaction) instanceof String faction)
                    members.add(new Member((String) entry.getKey(), faction, false, null, INSTANCE.rankOf(entry.getValue(), INSTANCE.mobRank)));
            }
        }
        if (INSTANCE.callStatic(INSTANCE.npcDefinitions) instanceof Map<?, ?> npcs) {
            for (Map.Entry<?, ?> entry : npcs.entrySet()) {
                if (!(INSTANCE.callOn(entry.getValue(), INSTANCE.npcFaction) instanceof String faction)) continue;
                Object role = INSTANCE.callOn(entry.getValue(), INSTANCE.npcRole);
                // Roles are records named after their job: Guard, Trader, Worker, Follower.
                String roleName = role == null ? null : role.getClass().getSimpleName().toLowerCase(Locale.ROOT);
                members.add(new Member((String) entry.getKey(), faction, true, roleName, INSTANCE.rankOf(entry.getValue(), INSTANCE.npcRank)));
            }
        }
        return members;
    }

    /**
     * Gives a Mobwright NPC a new place to keep to, so a guard sent somewhere stays there instead of walking back to
     * where it appeared. Does nothing for other entities, or with a Mobwright that can't.
     */
    public static void sendHome(Entity entity, BlockPos place) {
        if (INSTANCE == null || INSTANCE.setNpcHome == null || !INSTANCE.setNpcHome.getDeclaringClass().isInstance(entity)) return;
        INSTANCE.invoke(INSTANCE.setNpcHome, entity, place);
    }

    /** Whether Mobwright has a mob or NPC with this id. False without Mobwright. */
    public static boolean knows(String id) {
        if (INSTANCE == null) return false;
        return INSTANCE.callStatic(INSTANCE.mobDefinitions) instanceof Map<?, ?> mobs && mobs.containsKey(id)
                || INSTANCE.callStatic(INSTANCE.npcDefinitions) instanceof Map<?, ?> npcs && npcs.containsKey(id);
    }

    /**
     * Brings in a Mobwright mob or NPC, or an ordinary mob by its id ("minecraft:zombie"). Null without Mobwright,
     * for an unknown id, or if the game refused.
     */
    @Nullable
    public static Entity spawn(ServerLevel level, String id, Vec3 position, float yaw) {
        if (INSTANCE == null) return null;
        if (INSTANCE.callStatic(INSTANCE.npcDefinitions) instanceof Map<?, ?> npcs && npcs.get(id) != null)
            return (Entity) INSTANCE.callStatic(INSTANCE.placeNpc, level, npcs.get(id), position, yaw);
        return (Entity) INSTANCE.callStatic(INSTANCE.spawnAny, level, id, position, yaw);
    }

    /**
     * The ordinary mob behind a Mobwright mob, or an ordinary mob's own type. Null for NPCs and unknown ids.
     * Works without Mobwright too, for ordinary ids.
     */
    @Nullable
    public static EntityType<?> baseOf(String id) {
        if (INSTANCE != null) {
            if (INSTANCE.callStatic(INSTANCE.npcDefinitions) instanceof Map<?, ?> npcs && npcs.containsKey(id)) return null;
            return (EntityType<?>) INSTANCE.callStatic(INSTANCE.baseOf, id);
        }
        ResourceLocation key = ResourceLocation.tryParse(id);
        return key == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(key).orElse(null);
    }

    /**
     * Asks Mobwright to hold back its natural hostile spawns wherever {@code guard} says so.
     *
     * @return false without Mobwright, or with a Mobwright version that can't do this
     */
    public static boolean addSpawnGuard(BiPredicate<ServerLevel, BlockPos> guard) {
        if (INSTANCE == null || INSTANCE.addGuard == null) return false;
        INSTANCE.callStatic(INSTANCE.addGuard, guard);
        return true;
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
