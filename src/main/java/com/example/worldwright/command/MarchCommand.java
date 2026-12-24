package com.example.worldwright.command;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.director.Director;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.march.March;
import com.example.worldwright.march.MarchData;
import com.example.worldwright.march.MarchRules;
import com.example.worldwright.march.Orders;
import com.example.worldwright.territory.TerritoryData;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** /ww march ...: the groups factions have out, what they would send next, and sending one now. For admins. */
final class MarchCommand {
    private MarchCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> march() {
        return Commands.literal("march").requires(source -> source.hasPermission(2))
                .then(Commands.literal("list").executes(MarchCommand::list))
                .then(Commands.literal("options")
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                                .executes(MarchCommand::options)))
                .then(Commands.literal("send")
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                                .executes(context -> send(context, null))
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                Arrays.stream(March.Kind.values()).map(March.Kind::id), builder))
                                        .executes(context -> send(context, StringArgumentType.getString(context, "kind"))))));
    }

    private static int list(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        warnIfOff(source);
        ServerLevel level = source.getLevel();
        List<March> marches = MarchData.get(level).all();
        source.sendSuccess(() -> Component.literal(marches.isEmpty() ? "No groups are out in this dimension" : marches.size() + " group(s) out:"), false);
        for (March march : marches) {
            Faction faction = FactionRegistry.get(source.getServer()).get(march.faction());
            BlockPos pos = march.pos();
            MutableComponent line = Component.literal("  ").append(faction == null ? Component.literal(march.faction()) : faction.displayName().copy())
                    .append(Component.literal(": " + march.kind().id() + (march.returning() ? ", going home to " : " to ") + name(level, march.goal())
                            + ", at " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + ", " + makeup(march.members())
                            + (march.cargo() > 0 ? ", carrying " + Math.round(march.cargo()) + " strength" : "")
                            + (march.seen() ? ", in the world" : "")).withStyle(ChatFormatting.GRAY));
            source.sendSuccess(() -> line, false);
        }
        return marches.size();
    }

    private static int options(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        warnIfOff(source);
        Faction faction = WorldwrightCommand.faction(context, "faction");
        List<Orders.Order> orders = Orders.options(source.getLevel(), faction, MarchRules.current());
        source.sendSuccess(() -> faction.displayName().copy().append(Component.literal(orders.isEmpty()
                ? " has nothing to send a group for" : " could send, best first:")), false);
        for (Orders.Order order : orders.subList(0, Math.min(8, orders.size())))
            source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "  %.0f  %s from %s to %s: %s, costs %.0f strength",
                    order.score(), order.kind().id(), order.from().name(), order.to().name(), makeup(order.members()), order.cost()))
                    .withStyle(ChatFormatting.GRAY), false);
        return orders.size();
    }

    private static int send(CommandContext<CommandSourceStack> context, @Nullable String kindId) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        Faction faction = WorldwrightCommand.faction(context, "faction");
        March.Kind kind = kindId == null ? null : March.Kind.byId(kindId);
        if (kindId != null && kind == null) {
            source.sendFailure(Component.literal("No kind of group \"" + kindId + "\" (raid, help, supply or patrol)"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        March march = Orders.give(level, faction, MarchRules.current(), kind);
        if (march == null) {
            source.sendFailure(Component.literal(faction.name() + " has nothing to send a " + (kind == null ? "group" : kind.id()) + " for now"));
            return 0;
        }
        warnIfOff(source);
        source.sendSuccess(() -> faction.displayName().copy().append(Component.literal(" sends a " + march.kind().id() + " from "
                + name(level, march.home()) + " to " + name(level, march.target()) + ": " + makeup(march.members()))), true);
        return 1;
    }

    private static void warnIfOff(CommandSourceStack source) {
        String why = !Director.canSpawn() ? "Groups stand still: Mobwright isn't installed"
                : !MarchRules.current().enabled() ? "Groups stand still: marches are off in the config" : null;
        if (why != null) source.sendSuccess(() -> Component.literal(why).withStyle(ChatFormatting.RED), false);
    }

    private static String name(ServerLevel level, String anchorId) {
        Anchor anchor = TerritoryData.get(level).anchor(anchorId);
        return anchor == null ? "a lost anchor" : anchor.name();
    }

    /** "2 bandit, 1 bandit_chief". */
    private static String makeup(List<March.Member> members) {
        Map<String, Integer> counts = new TreeMap<>();
        for (March.Member member : members) counts.merge(member.id, 1, Integer::sum);
        return String.join(", ", counts.entrySet().stream().map(entry -> entry.getValue() + " " + entry.getKey()).toList());
    }
}
