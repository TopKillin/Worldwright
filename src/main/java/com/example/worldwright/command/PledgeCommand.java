package com.example.worldwright.command;

import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.Pledges;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** /ww pledge [faction|none]: which faction the player sides with. Anyone may use it. */
final class PledgeCommand {
    private PledgeCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> pledge() {
        return Commands.literal("pledge")
                .executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    Faction faction = Pledges.of(player);
                    context.getSource().sendSuccess(() -> faction == null
                            ? Component.literal("You side with no faction. Pledge with /ww pledge <faction>")
                            : Component.literal("You side with ").append(faction.displayName()), false);
                    return faction == null ? 0 : 1;
                })
                .then(Commands.literal("none").executes(context -> {
                    Pledges.set(context.getSource().getPlayerOrException(), null);
                    context.getSource().sendSuccess(() -> Component.literal("You no longer side with any faction"), false);
                    return 1;
                }))
                .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayerOrException();
                            Faction faction = WorldwrightCommand.faction(context, "faction");
                            String refusal = Pledges.refusal(player, faction);
                            if (refusal != null) {
                                context.getSource().sendFailure(Component.literal(refusal));
                                return 0;
                            }
                            Pledges.set(player, faction);
                            context.getSource().sendSuccess(() -> Component.literal("You now side with ").append(faction.displayName())
                                    .append(Component.literal(". Cores you place are founded for it, and you can capture its enemies' anchors.")
                                            .withStyle(ChatFormatting.GRAY)), false);
                            return 1;
                        }));
    }
}
