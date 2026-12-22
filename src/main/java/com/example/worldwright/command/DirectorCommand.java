package com.example.worldwright.command;

import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorState;
import com.example.worldwright.director.Director;
import com.example.worldwright.director.DirectorRules;
import com.example.worldwright.director.Job;
import com.example.worldwright.director.Ranks;
import com.example.worldwright.director.Roster;
import com.example.worldwright.director.Rosters;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.territory.TerritoryData;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** /ww director ... and /ww roster ... Reading is for everyone; spawning and reloading are for admins. */
public final class DirectorCommand {
    private static final SuggestionProvider<CommandSourceStack> JOBS = (context, builder) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Job.values()).map(Job::id), builder);

    private DirectorCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> director() {
        return Commands.literal("director")
                .then(Commands.literal("status").executes(DirectorCommand::status))
                .then(Commands.literal("pass").requires(source -> source.hasPermission(2)).executes(DirectorCommand::pass))
                .then(Commands.literal("spawn").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("job", StringArgumentType.word()).suggests(JOBS).executes(DirectorCommand::spawn)))
                .then(Commands.literal("traveler").requires(source -> source.hasPermission(2)).executes(DirectorCommand::traveler));
    }

    /** /ww director traveler: brings a traveler to you now. */
    private static int traveler(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        net.minecraft.server.level.ServerPlayer player = source.getPlayerOrException();
        var rules = com.example.worldwright.travel.Travelers.Rules.current();
        if (!Director.canSpawn(rules.npc()))
            throw new SimpleCommandExceptionType(Component.literal("No traveler: Mobwright has no NPC called " + rules.npc()
                    + ". See config/worldwright/travelers/README.txt")).create();
        var traveler = com.example.worldwright.travel.Travelers.summon(source.getLevel(), player, rules);
        if (traveler == null) throw new SimpleCommandExceptionType(Component.literal("No traveler: nowhere near you to stand")).create();
        source.sendSuccess(() -> Component.literal("A traveler is coming: ").append(traveler.getDisplayName())
                .append(" at " + traveler.blockPosition().toShortString()), true);
        return 1;
    }

    static LiteralArgumentBuilder<CommandSourceStack> roster() {
        return Commands.literal("roster")
                .then(Commands.literal("reload").requires(source -> source.hasPermission(2)).executes(DirectorCommand::reload))
                .then(Commands.literal("ruins").executes(context -> show(context.getSource(), "Ruins", Rosters.ruins())))
                .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                        .executes(context -> {
                            Faction faction = WorldwrightCommand.faction(context, "faction");
                            return show(context.getSource(), faction.name(), Rosters.of(faction.id()));
                        }));
    }

    // ------------------------------------------------------------------ /ww director

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        DirectorRules rules = DirectorRules.current();
        if (!Director.canSpawn()) source.sendSuccess(() -> Component.literal("The director is off: Mobwright isn't installed").withStyle(ChatFormatting.RED), false);
        else if (!rules.enabled()) source.sendSuccess(() -> Component.literal("The director is turned off in the config").withStyle(ChatFormatting.RED), false);
        BlockPos here = BlockPos.containing(source.getPosition());
        List<Anchor> near = new ArrayList<>();
        for (Anchor anchor : TerritoryData.get(level).anchors())
            if (anchor.pos().distSqr(here.atY(anchor.pos().getY())) <= rules.range() * rules.range()) near.add(anchor);
        if (near.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No anchors within " + (int) rules.range() + " blocks"), false);
            return 0;
        }
        Map<String, Map<Job, Integer>> counts = Director.counts(level);
        for (Anchor anchor : near) {
            Map<Job, Integer> out = counts.getOrDefault(anchor.id(), Map.of());
            MutableComponent line = Component.literal("  ");
            for (Map.Entry<Job, Integer> budget : Director.budgets(level, anchor, rules).entrySet()) {
                line.append(Component.literal(budget.getKey().id() + " " + out.getOrDefault(budget.getKey(), 0) + "/" + budget.getValue() + "   "));
            }
            if (anchor.state() != AnchorState.RUINED && anchor.owner() != null) {
                int raiders = out.getOrDefault(Job.RAID, 0);
                long wait = Director.raidWait(level, anchor);
                line.append(Component.literal(raiders > 0 ? "raiders out: " + raiders
                        : wait > 0 ? "next raid in " + Math.max(1, wait / 1200) + " min" : "can raid"));
            }
            source.sendSuccess(() -> WorldwrightCommand.summary(source, anchor), false);
            source.sendSuccess(() -> line.withStyle(ChatFormatting.GRAY), false);
            if (anchor.state() != AnchorState.RUINED && anchor.owner() != null) {
                TerritoryData data = TerritoryData.get(level);
                boolean seat = Director.seat(data, anchor.owner()) == anchor;
                String ranks = "  level " + Ranks.level(anchor.tier()) + ", ranks up to " + Ranks.maxRank(anchor.tier())
                        + ", guard points " + rules.guardPoints(anchor.strength() * anchor.state().factor, anchor.tier())
                        + (seat ? ", the faction's seat" : "") + ". " + anchor.owner() + " power "
                        + (int) Director.power(data, anchor.owner()) + ", raids up to "
                        + (int) (Director.power(data, anchor.owner()) / Ranks.POWER_PER_POINT) + " points";
                source.sendSuccess(() -> Component.literal(ranks).withStyle(ChatFormatting.DARK_GRAY), false);
            }
        }
        return near.size();
    }

    private static int pass(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (!Director.canSpawn()) {
            source.sendFailure(Component.literal("The director needs Mobwright"));
            return 0;
        }
        DirectorRules rules = DirectorRules.current();
        int spawned = Director.pass(source.getLevel(), source.getLevel().players(), rules, rules.maxSpawnsPerPass());
        source.sendSuccess(() -> Component.literal("Director pass: " + spawned + " came"), true);
        return spawned;
    }

    private static int spawn(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        String jobId = StringArgumentType.getString(context, "job");
        Job job = Job.byId(jobId);
        if (job == null) throw WorldwrightCommand.fail("No job called " + jobId + ". Jobs: "
                + Arrays.stream(Job.values()).map(Job::id).collect(Collectors.joining(", ")));
        BlockPos here = BlockPos.containing(source.getPosition());
        Anchor anchor = TerritoryData.get(source.getLevel()).nearestAnchor(here, DirectorRules.current().range());
        if (anchor == null) throw WorldwrightCommand.fail("No anchor within " + (int) DirectorRules.current().range() + " blocks");
        Object result = Director.spawnByHand(source.getLevel(), anchor, job, here);
        if (result instanceof String reason) throw WorldwrightCommand.fail(reason);
        List<?> came = (List<?>) result;
        String names = came.stream().map(entity -> ((Entity) entity).getName().getString()).collect(Collectors.joining(", "));
        source.sendSuccess(() -> Component.literal(job.id() + " for " + anchor.name() + ": " + names), true);
        return came.size();
    }

    // ------------------------------------------------------------------ /ww roster

    private static int show(CommandSourceStack source, String name, Roster roster) {
        String from = switch (roster.source()) {
            case "file" -> "from its file";
            case "mobwright" -> "every Mobwright mob and NPC of the faction";
            default -> "the default";
        };
        source.sendSuccess(() -> Component.literal(name + ": " + roster.entries().size() + " entr" + (roster.entries().size() == 1 ? "y" : "ies")
                + " (" + from + ")"), false);
        for (Roster.Entry entry : roster.entries()) {
            String jobs = entry.jobs().stream().map(Job::id).sorted().collect(Collectors.joining(", "));
            source.sendSuccess(() -> Component.literal("  " + entry.id() + "  rank " + entry.rank() + "  weight " + entry.weight()
                    + "  " + (jobs.isEmpty() ? "no jobs" : jobs)
                    + (entry.minTier().ordinal() > 0 ? "  from " + entry.minTier().id() : "")).withStyle(ChatFormatting.GRAY), false);
        }
        return roster.entries().size();
    }

    private static int reload(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        List<String> problems = new java.util.ArrayList<>(Rosters.load());
        problems.addAll(com.example.worldwright.expansion.FactionSettingsFiles.load());
        source.sendSuccess(() -> Component.literal("Rosters reloaded: " + Rosters.withFiles().size() + " faction file(s), "
                + com.example.worldwright.expansion.FactionSettingsFiles.withFiles().size() + " settings file(s)"
                + (problems.isEmpty() ? "" : ", " + problems.size() + " problem(s)")), true);
        for (String problem : problems) source.sendSuccess(() -> Component.literal("  " + problem).withStyle(ChatFormatting.YELLOW), false);
        return problems.isEmpty() ? 1 : 0;
    }
}
