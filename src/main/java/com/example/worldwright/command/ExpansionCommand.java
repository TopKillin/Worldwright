package com.example.worldwright.command;

import com.example.worldwright.expansion.FactionSettings;
import com.example.worldwright.expansion.FactionSettingsFiles;
import com.example.worldwright.expansion.GeneratedLand;
import com.example.worldwright.expansion.Sites;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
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
                                        .executes(context -> sites(context, IntegerArgumentType.getInteger(context, "count"))))));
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
        List<Sites.Site> sites = Sites.rank(source.getLevel(), faction, new GeneratedLand(source.getLevel()));
        FactionSettings settings = FactionSettingsFiles.of(faction.id());
        source.sendSuccess(() -> faction.displayName().copy().append(Component.literal(": " + sites.size() + " place(s) for a new camp ("
                + settings.temper().id() + (settings.likes().isEmpty() ? "" : ", likes " + String.join(" ", settings.likes()))
                + (settings.avoids().isEmpty() ? "" : ", avoids " + String.join(" ", settings.avoids())) + ")")), false);
        if (sites.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  None: it needs an anchor, and dry, flat, unowned land next to its own, away from homes, spawn and other anchors")
                    .withStyle(ChatFormatting.GRAY), false);
            return 0;
        }
        for (Sites.Site site : sites.subList(0, Math.min(count, sites.size()))) {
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
