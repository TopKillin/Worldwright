# Worldwright (NeoForge 1.21.1)

A living world: factions claim land with anchors, their borders grow and shrink on their own, and raids, captures and
ruins are remembered.

**Download:** get the jar from the [releases page](https://github.com/TopKillin/Worldwright/releases) and put it in your
`mods` folder. You need Minecraft 1.21.1 and NeoForge 21.1.150 or newer. On a server, the server and every player need
the same version. This is a beta, so back up your worlds.

Worldwright's territory, anchors, conflict and expansion work on their own. Two other mods are optional:

- [Mobwright](https://github.com/TopKillin/Mobwright) (0.1.0-beta.4 or newer): its factions, mobs and NPCs take part.
  Guards, patrols, raiding parties and travelers need it; without it, no mobs come.
- [MagicSpells](https://github.com/TopKillin/MagicSpellsNeo) (0.1.0-beta.5 or newer): spells can read and change territory.

## Start

1. Make a faction, unless Mobwright brings its own: `/ww faction create wolves The Wolves` (needs cheats or operator).
   It founds its first village, its seat, by itself.
2. Side with a faction: `/ww pledge wolves`.
3. Craft a camp core (a banner over a campfire, planks around it) and place it. That founds a camp for your faction.
   Each better core is made from the one before: outpost, village, fortress, capital.
4. Look at the land with `/ww map`, `/ww here` and `/ww borders on`.

## What happens

- **Territory:** anchors project influence over the land around them. Enough influence claims it.
- **Conflict:** anchors can be raided, captured, razed to ruins and reclaimed. `/ww history here` tells what happened.
- **Expansion:** every few days each faction may reclaim a ruin, upgrade an anchor or found a new camp. Buildings appear
  when someone comes near, and never replace what a player built.
- **The director:** sends guards, patrols and raiding parties for each faction, from its roster (needs Mobwright).
- **Marches:** factions send groups across the world: raids, patrols, supplies and help (needs Mobwright). Each group has
  its own members and keeps going when nobody is near. Come close and you meet them. Admins can follow them with
  `/ww march list`.
- **Travelers:** now and then an NPC comes by with rumours of far anchors (needs Mobwright).
- **Dimensions:** a faction can live in the Nether or the End. End factions settle beside End cities.

## Settings

- `config/worldwright/factions/`: where each faction likes to settle, its temper and its dimensions
- `config/worldwright/rosters/`: which mobs each faction sends
- `config/worldwright/travelers/`: the traveler
- Each folder has a `README.txt` that explains its files. `/ww roster reload` loads rosters and faction settings again.
- The server config has the numbers: costs, distances, how often things happen, and switches to turn parts off.

## Building

`gradlew build` puts the jar in `build/libs`. `gradlew runClient` starts the game with the mod. You need Java 21.
