The first beta of Worldwright: factions that claim land, fight over it and spread by themselves.

**Install:** put the jar below in the `mods` folder of a NeoForge 1.21.1 install (21.1.150 or newer). On a server, the server and every player need this version. This is a beta, so back up your worlds.

- Territory: craft and place anchor cores, from camp to capital, to claim land. See it with `/ww map` and `/ww borders on`
- Raid, capture, raze and reclaim anchors, with a history of what happened
- Factions found a first village by themselves, then expand, upgrade and rebuild ruins over time
- Guards and patrols for each faction, from its roster (needs Mobwright)
- Marches: factions choose who to send and where, for raids, patrols, supplies and help. Groups keep traveling when nobody is near, and you meet their members when you come close (needs Mobwright)
- Travelers who bring rumours of far anchors (needs Mobwright)
- Factions that live in the Nether or the End, with buildings to match

**Optional mods:** Mobwright 0.1.0-beta.4 or newer adds its factions, mobs and NPCs. MagicSpells 0.1.0-beta.5 or newer adds territory spells.

**Newest and least tested:** these pass the automated tests but have not been played in a real world yet:

- Factions following players through portals (off unless a faction's settings file turns it on)
- End factions settling beside End cities, and waiting for the dragon before they expand

**Good to know about marches:**

- Raids that nobody sees can weaken your anchors, but never capture an anchor that a player placed
- Admins can follow groups with `/ww march list`, and turn marches off in the server config
- Marches have been played in the Overworld, but not yet in the Nether or the End

**Known limits:** a group can stand still for a while on rough ground. It moves on once no player is within 48 blocks. Groups that cross a sea can't be seen until they reach land.

To start, see the [README](https://github.com/TopKillin/Worldwright#start).
