package com.example.worldwright.command;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.expansion.Expansion;
import com.example.worldwright.expansion.ExpansionData;
import com.example.worldwright.expansion.ExpansionRules;
import com.example.worldwright.expansion.FactionSettings;
import com.example.worldwright.expansion.FactionSettingsFiles;
import com.example.worldwright.expansion.PortalFollowing;
import com.example.worldwright.expansion.FollowData;
import com.example.worldwright.expansion.DragonWait;
import com.example.worldwright.expansion.GeneratedLand;
import com.example.worldwright.expansion.SeatData;
import com.example.worldwright.expansion.Seats;
import com.example.worldwright.expansion.Sites;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.TerritoryData;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Locale;

/** /ww expand ... : what factions would do to grow. For admins. */
final class ExpansionCommand {
    private ExpansionCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> expand() {
        return Commands.literal("expand").requires(source -> source.hasPermission(2))
                .then(Commands.literal("site")
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                                .executes(context -> sites(context, 5))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 50))
                                        .executes(context -> sites(context, IntegerArgumentType.getInteger(context, "count"))))))
                .then(Commands.literal("turn")
                        .executes(context -> turn(context, null))
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                                .executes(context -> turn(context, StringArgumentType.getString(context, "faction")))))
                .then(Commands.literal("seat")
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                                .executes(context -> seat(context, false))
                                .then(Commands.literal("found").executes(context -> seat(context, true)))))
                .then(Commands.literal("status")
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                                .executes(ExpansionCommand::status)));
    }

    /** An expansion turn now, in this dimension, for every faction or one. The timer for the next turn doesn't change. */
    private static int turn(CommandContext<CommandSourceStack> context, String id) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        List<Expansion.Outcome> outcomes;
        if (id == null) {
            outcomes = Expansion.runTurn(level, new GeneratedLand(level));
        } else {
            Faction faction = FactionRegistry.get(source.getServer()).get(id);
            if (faction == null) {
                source.sendFailure(Component.literal("No faction \"" + id + "\""));
                return 0;
            }
            outcomes = List.of(Expansion.turn(level, faction, new GeneratedLand(level)));
        }
        if (!ExpansionRules.current().enabled())
            source.sendSuccess(() -> Component.literal("Expansion is off in the config; this turn ran because you asked").withStyle(ChatFormatting.YELLOW), false);
        int done = 0;
        for (Expansion.Outcome outcome : outcomes) {
            if (outcome.kind() != null) done++;
            Component line = outcome.faction().displayName().copy()
                    .append(Component.literal(" " + outcome.note() + (outcome.kind() == null ? "" : " (spent " + Math.round(outcome.cost()) + " power)"))
                            .withStyle(outcome.kind() == null ? ChatFormatting.GRAY : ChatFormatting.WHITE));
            source.sendSuccess(() -> line, true);
        }
        return done;
    }

    /** The best places for the faction's seat in its first dimension, or, with "found", founds it there now. */
    private static int seat(CommandContext<CommandSourceStack> context, boolean found) {
        CommandSourceStack source = context.getSource();
        String id = StringArgumentType.getString(context, "faction");
        Faction faction = FactionRegistry.get(source.getServer()).get(id);
        if (faction == null) {
            source.sendFailure(Component.literal("No faction \"" + id + "\""));
            return 0;
        }
        ResourceKey<Level> dimension = FactionSettingsFiles.of(faction.id()).seatDimension();
        ServerLevel level = source.getServer().getLevel(dimension);
        if (level == null) {
            source.sendFailure(Component.literal("There's no dimension " + dimension.location() + " for the seat of " + faction.name()));
            return 0;
        }
        if (found) {
            Anchor seat = Seats.found(level, faction, new GeneratedLand(level));
            if (seat == null) {
                source.sendFailure(Component.literal("Found no place for the seat of " + faction.name()));
                return 0;
            }
            source.sendSuccess(() -> Component.literal("Founded ").append(goTo(seat.name(), seat.pos(), dimension)), true);
            return 1;
        }
        List<Seats.Site> sites = Seats.rank(level, faction, new GeneratedLand(level), 5);
        SeatData seats = SeatData.get(source.getServer());
        String seatId = seats.seat(faction.id());
        Anchor current = seatId == null ? null : TerritoryData.get(level).anchor(seatId);
        source.sendSuccess(() -> faction.displayName().copy().append(Component.literal(current != null ? ": seat is " + current.name()
                + " at " + current.pos().toShortString() : seats.done(faction.id()) ? ": needs no seat" : ": no seat yet")), false);
        source.sendSuccess(() -> Component.literal("  The best " + sites.size() + " place(s) for a seat in " + dimension.location() + ":").withStyle(ChatFormatting.GRAY), false);
        for (Seats.Site site : sites) {
            Component line = Component.literal("  ").append(goTo(site.pos().getX() + " " + site.pos().getY() + " " + site.pos().getZ(), site.pos(), dimension))
                    .append(Component.literal("  score " + String.format(Locale.ROOT, "%.0f", site.score()) + "  " + site.biome()
                            + (site.avoided() ? "  (avoided)" : "")).withStyle(ChatFormatting.GRAY));
            source.sendSuccess(() -> line, false);
        }
        return sites.size();
    }

    /** Text that suggests a /tp there, across dimensions, when clicked. */
    private static Component goTo(String text, BlockPos pos, ResourceKey<Level> dimension) {
        String where = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        return Component.literal(text).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/execute in " + dimension.location() + " run tp @s " + where))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to go there"))));
    }

    /** Where a faction stands for expansion, and when the next turn is. */
    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String id = StringArgumentType.getString(context, "faction");
        Faction faction = FactionRegistry.get(source.getServer()).get(id);
        if (faction == null) {
            source.sendFailure(Component.literal("No faction \"" + id + "\""));
            return 0;
        }
        ServerLevel level = source.getLevel();
        ExpansionRules rules = ExpansionRules.current();
        Expansion.Standing standing = Expansion.standing(level, faction);
        source.sendSuccess(() -> faction.displayName().copy().append(Component.literal(": power " + Math.round(standing.power())
                + ", " + Math.round(standing.spare()) + " to spare, " + standing.anchors().size() + " of " + standing.maxAnchors()
                + " anchor(s)" + (standing.losing() ? ", losing a war" : "")
                + (FactionSettingsFiles.of(faction.id()).expands() ? "" : ", doesn't expand (settings file)"))), false);
        long now = level.getGameTime();
        for (Anchor anchor : standing.anchors()) {
            String full = anchor.fullSince() == Anchor.NONE ? "" : ", full for " + days(now - anchor.fullSince()) + " day(s)";
            source.sendSuccess(() -> Component.literal("  " + anchor.name() + ": " + anchor.tier().id() + ", strength "
                    + Math.round(anchor.strength()) + "/" + Math.round(anchor.tier().maxStrength) + full
                    + (anchor.paper() ? ", paper" : "") + (anchor == standing.upgrade() ? "  <- next to go up a tier" : ""))
                    .withStyle(ChatFormatting.GRAY), false);
        }
        FollowData.get(source.getServer()).of(faction.id()).forEach((dimension, lead) -> source.sendSuccess(() -> Component.literal(
                "  Followed players into " + dimension.location() + " from " + lead.from().location()
                        + (lead.pos() == null ? "" : ", its first camp to go near " + lead.pos().toShortString()))
                .withStyle(ChatFormatting.GRAY), false));
        if (DragonWait.waits(level)) source.sendSuccess(() -> Component.literal("  Waits here until the dragon is killed")
                .withStyle(ChatFormatting.GRAY), false);
        long next = ExpansionData.get(level).nextTurn();
        String when = !rules.enabled() ? "Expansion is off in the config"
                : next == ExpansionData.NONE ? "The first turn is being planned"
                : "Next turn in " + days(Math.max(0, next - now)) + " day(s)";
        source.sendSuccess(() -> Component.literal("  " + when + "; costs: reclaim " + Math.round(rules.reclaimCost())
                + ", found " + Math.round(rules.foundCost()) + ", upgrade " + Math.round(rules.upgradeCost(AnchorTier.OUTPOST)) + "/"
                + Math.round(rules.upgradeCost(AnchorTier.VILLAGE)) + "/" + Math.round(rules.upgradeCost(AnchorTier.FORTRESS)) + "/"
                + Math.round(rules.upgradeCost(AnchorTier.CAPITAL))).withStyle(ChatFormatting.DARK_GRAY), false);
        return standing.anchors().size();
    }

    /** "1.5". */
    private static String days(long ticks) {
        return String.format(Locale.ROOT, "%.1f", ticks / 24000.0);
    }

    /** The best places for the faction's next camp, best first. */
    private static int sites(CommandContext<CommandSourceStack> context, int count) {
        CommandSourceStack source = context.getSource();
        String id = StringArgumentType.getString(context, "faction");
        Faction faction = FactionRegistry.get(source.getServer()).get(id);
        if (faction == null) {
            source.sendFailure(Component.literal("No faction \"" + id + "\""));
            return 0;
        }
        List<Sites.Site> sites = Sites.rank(source.getLevel(), faction, new GeneratedLand(source.getLevel()), count);
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        source.sendSuccess(() -> faction.displayName().copy().append(Component.literal(": the best " + sites.size() + " place(s) for a new camp ("
                + settings.temper().id() + (settings.likes().isEmpty() ? "" : ", likes " + String.join(" ", settings.likes()))
                + (settings.avoids().isEmpty() ? "" : ", avoids " + String.join(" ", settings.avoids())) + ")")), false);
        if (!PortalFollowing.livesIn(source.getServer(), faction, source.getLevel().dimension())) {
            String home = String.join(", ", settings.home().stream().map(key -> key.location().toString()).toList());
            source.sendSuccess(() -> Component.literal("  It doesn't live in this dimension, so it won't settle here by itself (it lives in "
                    + home + ")").withStyle(ChatFormatting.GRAY), false);
        }
        if (sites.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  None: it needs an anchor, and dry, flat, unowned land next to its own, away from homes, spawn and other anchors")
                    .withStyle(ChatFormatting.GRAY), false);
            return 0;
        }
        for (Sites.Site site : sites) {
            BlockPos pos = site.pos();
            String where = pos.getX() + " " + pos.getY() + " " + pos.getZ();
            Component line = Component.literal("  " + where).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/tp @s " + where))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to go there"))))
                    .append(Component.literal("  score " + String.format(Locale.ROOT, "%.0f", site.score()) + "  " + site.biome()
                            + (site.avoided() ? "  (avoided)" : "")).withStyle(ChatFormatting.GRAY));
            source.sendSuccess(() -> line, false);
        }
        return sites.size();
    }
}
