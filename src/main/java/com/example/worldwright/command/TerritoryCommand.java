package com.example.worldwright.command;

import com.example.worldwright.ModAttachments;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.BorderWatch;
import com.example.worldwright.territory.Cell;
import com.example.worldwright.territory.CellPos;
import com.example.worldwright.territory.InfluencePass;
import com.example.worldwright.territory.Simulation;
import com.example.worldwright.territory.TerritoryData;
import com.example.worldwright.travel.Rumours;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** /ww here, /ww map and /ww sim. */
final class TerritoryCommand {
    /** Cells from the player to each edge of /ww map: 7 makes a 15 × 15 grid. */
    private static final int MAP_REACH = 7;
    private static final String SQUARE = "█";
    /** Your own cell: shaded, in the cell's color. As wide as {@link #SQUARE} in Minecraft's font, so rows stay lined up. */
    private static final String YOU = "▓";
    /** A cell with an anchor a traveler told you about: in the cell's color, as wide as {@link #SQUARE}. */
    private static final String HEARD = "▒";

    private static final SimpleCommandExceptionType NOT_HERE =
            new SimpleCommandExceptionType(Component.literal("Territory is off in this dimension (see worldwright-server.toml)"));

    private TerritoryCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> here() {
        return Commands.literal("here").executes(TerritoryCommand::here);
    }

    static LiteralArgumentBuilder<CommandSourceStack> map() {
        return Commands.literal("map").executes(TerritoryCommand::map);
    }

    /** /ww borders [on|off]: the particle overlay. Anyone may use it. With no argument it switches. */
    static LiteralArgumentBuilder<CommandSourceStack> borders() {
        return Commands.literal("borders")
                .executes(context -> setBorders(context, !BorderWatch.overlayOn(context.getSource().getPlayerOrException())))
                .then(Commands.literal("on").executes(context -> setBorders(context, true)))
                .then(Commands.literal("off").executes(context -> setBorders(context, false)));
    }

    private static int setBorders(CommandContext<CommandSourceStack> context, boolean on) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        BorderWatch.setOverlay(player, on);
        context.getSource().sendSuccess(() -> on
                ? Component.literal("Border overlay on: colored particles line the edges of claimed land near you. /ww borders off to hide it.")
                : Component.literal("Border overlay off"), false);
        return on ? 1 : 0;
    }

    static LiteralArgumentBuilder<CommandSourceStack> sim() {
        return Commands.literal("sim").requires(source -> source.hasPermission(2))
                .then(Commands.literal("step")
                        .executes(context -> step(context, 1))
                        .then(Commands.argument("passes", IntegerArgumentType.integer(1, 1000))
                                .executes(context -> step(context, IntegerArgumentType.getInteger(context, "passes")))))
                .then(Commands.literal("pause").executes(context -> setPaused(context, true)))
                .then(Commands.literal("resume").executes(context -> setPaused(context, false)));
    }

    // ------------------------------------------------------------------ /ww here

    private static int here(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerLevel level = territoryLevel(source);
        TerritoryData data = TerritoryData.get(level);
        FactionRegistry registry = FactionRegistry.get(source.getServer());
        long pos = data.cellOf(BlockPos.containing(source.getPosition()));
        Cell cell = data.cell(pos);
        source.sendSuccess(() -> Component.literal("Cell " + CellPos.toString(pos) + ": ").append(control(registry, cell)), false);
        if (cell == null || cell.size() == 0) {
            source.sendSuccess(() -> Component.literal("  No faction has influence here").withStyle(ChatFormatting.GRAY), false);
            return 0;
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < cell.size(); i++) order.add(i);
        order.sort(Comparator.comparingDouble(i -> -cell.influenceAt(i)));
        for (int i : order) {
            Faction faction = registry.byIndex(cell.factionAt(i));
            if (faction == null) continue;
            String value = InfluencePass.format(cell.influenceAt(i));
            source.sendSuccess(() -> Component.literal("  ").append(faction.displayName())
                    .append(Component.literal(" " + value).withStyle(ChatFormatting.GRAY)), false);
        }
        return cell.size();
    }

    // ------------------------------------------------------------------ /ww map

    private static int map(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerLevel level = territoryLevel(source);
        TerritoryData data = TerritoryData.get(level);
        FactionRegistry registry = FactionRegistry.get(source.getServer());
        long center = data.cellOf(BlockPos.containing(source.getPosition()));
        int cx = CellPos.x(center), cz = CellPos.z(center);
        Set<Faction> shown = new LinkedHashSet<>();
        boolean anyContested = false;
        // Anchors a traveler told this player about, by cell.
        Map<Long, List<Anchor>> heard = new HashMap<>();
        if (source.getEntity() instanceof ServerPlayer player) {
            Rumours rumours = player.getData(ModAttachments.RUMOURS);
            String dimension = level.dimension().location().toString();
            for (Anchor anchor : data.anchors()) {
                if (rumours.heardAt(dimension, anchor.id()) >= 0) heard.computeIfAbsent(data.cellOf(anchor.pos()), k -> new ArrayList<>()).add(anchor);
            }
        }
        boolean anyHeard = false;

        source.sendSuccess(() -> Component.literal("Territory around you (north is up, hover a square for details):"), false);
        // North is -z, so rows go from small z to large z.
        for (int dz = -MAP_REACH; dz <= MAP_REACH; dz++) {
            MutableComponent row = Component.literal("");
            for (int dx = -MAP_REACH; dx <= MAP_REACH; dx++) {
                long pos = CellPos.pack(cx + dx, cz + dz);
                Cell cell = data.cell(pos);
                Faction owner = cell == null ? null : registry.byIndex(cell.controller());
                boolean contested = cell != null && cell.contested();
                anyContested |= contested;
                if (owner != null) shown.add(owner);
                Style style = owner != null && !contested ? Style.EMPTY.withColor(owner.color())
                        : Style.EMPTY.withColor(contested ? ChatFormatting.WHITE : ChatFormatting.DARK_GRAY);
                MutableComponent hover = Component.literal("Cell " + CellPos.toString(pos) + (dx == 0 && dz == 0 ? " (you)" : "") + "\n")
                        .append(control(registry, cell));
                List<Anchor> here = heard.getOrDefault(pos, List.of());
                for (Anchor anchor : here) {
                    Faction anchorOwner = anchor.owner() == null ? null : registry.get(anchor.owner());
                    hover.append(Component.literal("\nHeard of: " + anchor.name() + ", " + (anchorOwner == null
                            ? "ruins" : anchor.tier().displayName().toLowerCase(java.util.Locale.ROOT) + " of " + anchorOwner.name())));
                }
                anyHeard |= !here.isEmpty();
                // You are the shaded square in the middle.
                row.append(Component.literal(dx == 0 && dz == 0 ? YOU : here.isEmpty() ? SQUARE : HEARD)
                        .withStyle(style.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover))));
            }
            source.sendSuccess(() -> row, false);
        }

        MutableComponent legend = Component.literal(YOU + " you").withStyle(ChatFormatting.GRAY);
        for (Faction faction : shown) legend.append("  ").append(Component.literal(SQUARE + " ").withStyle(Style.EMPTY.withColor(faction.color())))
                .append(faction.displayName());
        if (anyContested) legend.append(Component.literal("  " + SQUARE + " contested").withStyle(ChatFormatting.WHITE));
        legend.append(Component.literal("  " + SQUARE + " unclaimed").withStyle(ChatFormatting.DARK_GRAY));
        if (anyHeard) legend.append(Component.literal("  " + HEARD + " an anchor you heard of").withStyle(ChatFormatting.GRAY));
        source.sendSuccess(() -> legend, false);
        return shown.size();
    }

    // ------------------------------------------------------------------ /ww sim

    private static int step(CommandContext<CommandSourceStack> context, int passes) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerLevel level = territoryLevel(source);
        int changes = 0;
        for (int i = 0; i < passes; i++) changes += Simulation.runPass(level).size();
        int total = changes;
        source.sendSuccess(() -> Component.literal("Ran " + passes + " pass(es) here; " + total + " cell change(s)"), true);
        return passes;
    }

    private static int setPaused(CommandContext<CommandSourceStack> context, boolean paused) {
        Simulation.setPaused(paused);
        context.getSource().sendSuccess(() -> Component.literal(paused
                ? "Territory simulation paused until /ww sim resume or a restart"
                : "Territory simulation resumed"), true);
        return 1;
    }

    // ------------------------------------------------------------------ helpers

    private static ServerLevel territoryLevel(CommandSourceStack source) throws CommandSyntaxException {
        ServerLevel level = source.getLevel();
        if (!Simulation.enabledIn(level)) throw NOT_HERE.create();
        return level;
    }

    /** "Ashen Empire", "Contested (Ashen Empire holds it)" or "Unclaimed". */
    private static MutableComponent control(FactionRegistry registry, Cell cell) {
        Faction owner = cell == null ? null : registry.byIndex(cell.controller());
        if (cell != null && cell.contested()) {
            MutableComponent text = Component.literal("Contested").withStyle(ChatFormatting.WHITE);
            if (owner != null) text.append(Component.literal(" (").append(owner.displayName()).append(" holds it)"));
            return text;
        }
        if (owner != null) return owner.displayName();
        return Component.literal("Unclaimed").withStyle(ChatFormatting.DARK_GRAY);
    }
}
