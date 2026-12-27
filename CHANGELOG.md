## 1.63.0-26.2 — 2026-12-27

- New languages: Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.
- Permission descriptions are in English.

## 1.62.0-26.2 — 2026-12-26

- Needs Vystorm Core 0.91.0 or newer.
- YAML error handling now comes from Vystorm Core. As before, a broken config.yml is left unchanged and named with its line and column (at start world changes wait until it is fixed, on a reload the last good settings stay), the settings menu never saves over it, and a broken regrowth or fruit tree file is copied aside and not written again until the next restart.

## 1.61.2-26.2 — 2026-12-26

- config.yml: the settings that still had no explanation of their own (coal prices per tree size, forest mix and ground cover groups, world tree and fungus sizes, timber details and the feature switches) now have a short comment. No setting, default or behaviour changed, and an existing config.yml is kept as it is.

## 1.61.1-26.2 — 2026-12-22

- config.yml: every setting now has a short explanation in plain English, which the config editor (/vadmin config) shows as well. No setting, default or behaviour changed, and an existing config.yml is kept as it is.

## 1.61.0-26.2 — 2026-12-20

- Tidier menus. The tree hub (`/customtrees`) lists the planting helper and the herbarium first. Admins with `customtrees.master` get a "Master tree" button there; before, that page opened only with `/customtrees master` or bone meal on a 25x25 square.
- Herbarium (`/customtrees herbarium`): the line under the title is gone, because the rank and progress bar already say the same. "Planting helper" now comes before "Top foresters". The plant details no longer repeat the "x/y forms" count from the list next to them, and the "next task" button no longer has a hint that repeats its own label.
- Planting helper (`/customtrees plant`): the line under the title is gone too. The hedge length picker is now called "Length" instead of repeating the tab name "Hedge rows". "Switch off" can only be clicked while a pattern is active. On the Sapling tab, the how-to text is no longer repeated as a button hint.
- Master tree page: "Back to the species rune" is now just "Species rune (...)", and the registry button looks like the other buttons.
- Guide (`/customtrees guide`): shorter page titles, and some page titles in French, Italian, Brazilian Portuguese and Russian are now translated properly. Better Italian, French and Brazilian Portuguese hedge instructions.
- Requires Vystorm Core 0.88.0 or newer, as before.

## 1.60.0-26.2 — 2026-12-17

- Everything is on by default again (with Vystorm Core 0.85.0 or newer): a new install starts with all features on, exactly as shipped, and there is no "click to set it up" line any more. Switch off what you do not want in `/vadmin features CustomTrees` or in the setup wizard (`/vadmin setup CustomTrees`), which is now optional. Noisy chat messages are off by default. A server that installed this plugin with Core 0.84.0 and never changed it gets its features switched on once when Core 0.85.0 starts; anything you chose yourself stays as it is.
- Felled trees count for Vystorm Skills and for quests (break, mine and gather objectives) once per block, when the blocks are really gone. A tree that stops falling at a claim border no longer counts. Needs Vystorm Core 0.88.2; with an older Core everything counts as before.
- Fruit picked from a fruit tree now counts too: XP in Vystorm Skills and harvest objectives in quests, per piece.
- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Apart from the points above, commands, permissions, configs and saved data stay the same.
- Requires Vystorm Core 0.88.0 or newer.

## 1.59.0-26.2 — 2026-12-16

- Runs on Folia. Growth, timber, orchards, gardens, master and world trees and the new-chunk pass each run on the thread of their own region there. `/customtrees repair` is not available on Folia and says so. Paper, Purpur and Spigot work as before.
- Needs Vystorm Core 0.88.0.
- Forest spreading (`forest-spread.enabled`, on): a sapling that dropped from leaves by itself and lies on grass, dirt, moss or podzol until it despawns takes root there now and then (`forest-spread.chance`, default 0.25; mangrove propagules on mud and clay too). Saplings a player threw stay items. Never in caves, on paths or farmland, within two blocks of another sapling or trunk, or where the area flag tree-regrowth is denied. Also in the setup wizard group "Timber and regrowth".

## 1.58.1-26.2 — 2026-12-12

- French, Italian, Brazilian Portuguese and Russian: the herbarium leaderboard now has a proper name in command help and tab completion (`classement`, `classifica`, `ranking`, `рейтинг`) instead of a word-for-word "top". The old words and `top` still work.
- Brazilian Portuguese and Italian: the "Top foresters" list title is translated.

## 1.58.0-26.2 — 2026-12-09

- New installs start with all gameplay features off. They switch on when you run the setup wizard: Vystorm Core shows admins a "Click to set it up" line when they join, or type `/vadmin setup CustomTrees` (from the console `/vadmin setup CustomTrees all`). Existing servers keep their current settings.
- Needs Vystorm Core 0.84.0.

## 1.57.1-26.2 — 2026-12-07

- Requires Vystorm Core again (the no-Core Lite mode was removed).
- A new herbarium rank no longer posts a chat line to everyone online. Players nearby see it at the player instead: green sparks and an amethyst chime. Set `herbarium.announce-ranks-in-chat: true` to get the chat line back (it still needs `herbarium.announce-ranks`).

## 1.57.0-26.2 — 2026-12-06

- Use a bone block on a sapling tree to grow a crown 35% wider and taller with the same trunk. Adjust the multiplier with `settings.crown-scale`. Core versions without crown expansion grow the usual shape.

## 1.56.3-26.2

- On shallow flat worlds, 10×10 sapling trees keep their crown size when even the shortest roots would reach below the world floor. Roots stop at the floor and crowns still respect the build ceiling.

## 1.56.2-26.2

- World changes wait for a valid startup configuration. Damaged orchard, forest regrowth and Herbarium files pause their stores.
- Master trees record the blocks they replace, check their restoration records before removal, checkpoint removal progress and resume when their world loads.
- Fruit trees respect denied interactions, reserve planting capacity and ripen over elapsed intervals. Harvest at a trunk or fruit-bearing leaf. Orchard saves are batched.
- Harvesting at the trunk base takes priority over shaking. World trees grow around neighboring fruit-marked saplings.
- Bred saplings retain their profile on harvest. Planting checks the whole footprint and offers retry and repeat controls. Inspect traded saplings in your language.
- World-tree previews show fitted dimensions. Busy growers can queue, heavily obstructed squares require confirmation and paid glowstone growth quotes its price.
- Timber tracks the initiating axe and offers a personal setting for inventory saplings. Herbarium discovery and server rank notices have separate preferences.
- Added a Simplified Chinese tutorial, live tutorial visibility and a short localized status command. Use `/customtrees status details` for the counters.

## 1.56.1-26.2 — 2026-12-04

- In Lite mode, nearby players now see the whole custom tree in the tick it grows, without reloading the chunk.

## 1.56.0-26.2 — 2026-12-03

- Open the tree hub with `/customtrees` or `/vtrees`. Sapling tools are available independently of the planting helper. Breeding previews both parents before consuming them.
- Choose any supported hedge length in the planting menu and see the plant count, expiry and repeat mode. Command completion follows server limits.
- Browse forester standings, search saved collectors and inspect master trees by world. Removing a master tree requires confirming the tree you previewed.
- Loaded-world repairs show per-world counts first. Applying the scan repairs only the reviewed candidates.
- CustomTrees now starts even if Vystorm Core is missing, disabled or too old. It tells operators which version to install when they join and writes the same notice to the console. Vanilla trees grow normally. Install Core 0.65.0 or newer and restart to enable custom trees and the other features.

## 1.55.0-26.2 — 2026-12-02

- The crowns of the world forms keep the outline of their world tree at 3x3 and 5x5. Leaf pads shrink with the tree, and only thin twigs get extra leaves along a limb, so an acacia keeps its long bare stem and a flat crown with visible limbs, and a cherry 5x5 its separate blossom clouds. All species use the world tree's crown proportion; the extra crown radius of jungle, acacia, cherry, dark oak, mangrove and pale oak and the smaller one of birch and spruce are gone. Most world forms have fewer leaf blocks than before (at 3x3 often a third to a half), the spruce a few more. Every leaf stays within 6 blocks of wood, so nothing decays.
- New setting `settings.world-form-percent-by-species`: a share per species and size, for example `cherry: {giant: 0}`. Species and sizes that are not listed use `giant-world-form-percent` and `colossal-world-form-percent`. Cherry giants are at 0 by default, because at 3x3 the cherry's blossom clouds run into one; cherry colossi keep the share of 50. A config.yml without the section works the same way. To get cherry world forms at 3x3, set `cherry: {giant: 50}`. The cherry giant value is also in `/vadmin config`.

## 1.54.0-26.2 — 2026-11-30

- With Vystorm Core 0.74.0 or newer and Vystorm Protect, open **Plugins** in an area's menu to control whole-tree felling, custom growth, giant saplings, new-chunk trees and ground cover, forest regrowth, shaking, fruit trees and gardening. Without this integration, trees behave as before. The existing timber region rule still applies.

## 1.53.0-26.2 — unreleased (2026-11-29)

- Master trees: a 25x25 square of one plant grows a tree from the planted ground up to the build height of the world. All fifteen kinds have their own shape: King Oak, Candelabra Sequoia (spruce), White Grove (birch), Strangler Tower (jungle), Sky Table (acacia), Fortress (dark oak), Walking Giant (mangrove), Weeping Veil (cherry), Hollow Watcher (pale oak), Torch Cluster (poplar), Lush Giant (azalea), Spotted Pagoda (red mushroom), Shelf Stand (brown mushroom), Burning Giant (crimson fungus) and Spiral Stair (warped fungus). Mushrooms, fungi and azalea bushes count as the square's plants. Poplar is offered only on Minecraft 26.3 with Vystorm Core 0.74.0, pale oak only where the game has it.
- Admins only: planting a master tree needs the new permission `customtrees.master` (operators by default). It is not part of `customtrees.*` or any player default; once it is set for someone, it decides for operators too. Everyone else never sees anything of it: no menu tab, no 25x25 planting pattern, no herbarium entry, and a 25x25 square of saplings behaves as before for them.
- How to plant: an admin plants the square (the planting helper has a 25x25 pattern for admins: `/customtrees plant 25x25` or the menu), right-clicks it with bone meal, and the master tree menu opens. It is also a tab of the planting menu in `/vmenu`. There the admin picks the runes, rings, veins and the direction the first rune faces, sees a preview line (runes, rings, veins, facing, about how many blocks and seconds), and presses "Grow". Without Core screens the same choices are in a chest menu.
- Runes: Elder Futhark runes are burned into the trunk (or the stem of mushrooms and fungi): glowing froglight strokes, terracotta close around them, then basalt and blackstone scattered into the bark. Every kind has its own rune and colour pair, preselected in the menu; any of the 24 runes can be chosen, up to four, one on each side of the trunk, which then form a band. Rings (rough burnt bands above and below) are off for one rune and on for a band unless switched; styles: rough, plain, zigzag. Veins (glowing seams from the roots up into the rune) are an option, off by default. All of this is chosen before the tree grows and cannot be changed afterwards. Rune, ring and vein blocks drop nothing when broken (`master-trees.decoration-drops`).
- The shapes are settings, not fixed block lists: `masters.yml` in the plugin folder (written on the first start, with comments) describes every master tree as a list of named pieces with numbers (stem, roots, limbs with their own crown domes, the strangler lattice, the spiral of shelf caps, tables, legs and gate, curtains, ...). Numbers can be shares of the tree height and crown radius, and ranges are rolled from the seed, so the same place always grows the same tree while two trees of one kind differ. A broken entry is named with its path (for example `masters.oak.pieces[2].reech: unknown setting of roots`), that master uses its built-in default, and the console shows one line. `/customtrees reload` reads the file again. A grown tree keeps a copy of the recipe it was grown from.
- Rules checked before a single block is placed: the crown reaches at least a third further than the roots (the roots are shortened first, then the crown is widened, otherwise the growth is refused with a message); the block count stays under `master-trees.max-blocks` (default 750,000) and the crown under `master-trees.max-crown-radius` (160); the whole footprint lies inside the world border; and no protected Core region (claims, plots, spawn, structures) lies anywhere in the footprint, at any height. The region in the way is named, and nothing is placed. Other plugins can refuse the square itself through the normal growth event.
- Height: every height in a master tree is a share of the room between the planted ground and the build height (or the Nether roof), so the tree is never cut off at the top. On high ground the whole tree is smaller; with less than `master-trees.min-height` (80 blocks) it is refused. The broad kinds keep their shape: the Sky Table ends at about two thirds of the room, the Fortress and the Weeping Veil at about 60 %.
- Growing does not stall the server: the tree is placed chunk by chunk from the trunk outward, each chunk from the bottom up, with at most `blocks-per-tick` blocks (1024), `leaves-per-tick` leaves (768) and `max-ms-per-tick` milliseconds (8) per tick. Only the chunk being built and `chunks-ahead` (4) more are held loaded; each is released when it is done. On the test servers a 460,000-block King Oak took 28 seconds, the server tick stayed at 1 to 2 ms on average, and the worst single tick during a growth was under 100 ms (17 ms on Paper 1.20.6) once the server was warmed up. The plan holds 8 bytes per block (about 4 MB for a big tree, twice that while it is placed).
- A server stop in the middle of a growth is no problem: progress is saved every `save-seconds` (5) and when the server stops, and the next start continues at the saved block.
- Leaves of master trees never decay (they are placed as persistent leaves). Timber never fells, animates or scans a master tree: breaking one of its logs breaks only that block.
- `/customtrees master remove` (stand at or under the tree, then confirm in chat) takes a master tree down chunk by chunk and puts back everything it replaced: ground, roots in the dirt, the plants of the square. Blocks changed by players since the tree grew are left as they are. `/customtrees master list` lists all master trees. A tree's record lives in `plugins/CustomTrees/masters/`; removed trees are moved to `masters/removed/`.
- CoreProtect: the wood of a master tree is logged as placed by CustomTrees, up to `coreprotect-max-entries` (25,000) per tree, trunk and roots first; leaves are not logged.
- Herbarium: an admin who grows a master tree gets a herbarium entry for it that only admins see; it does not count for the collection or the ranks.
- The King Oak is reworked: a very thick, short, fluted bole with the door right under the rune on the front, heavy limbs that leave it early and fork again, in overlapping storeys up a strong leader to the build height, and one broad, lumpy, connected crown of many domes of different sizes with sky holes; a few limbs dip low on one side. No more bare pole between a ring of low domes and one dome on top. The inside of the door is charred, so it reads as a dark opening. About 700,000 blocks on a 384-high world. The earlier King Oak recipe is kept in `masters.yml` under `retired` (not used).
- The Strangler Tower (jungle master) is reworked: the woven strangler bole sways in an S and narrows upwards with sky between its strands, stands on tall plank fins and sends a few thick strands down to the ground at an angle; three crowns on long side limbs at different heights and sides lead up to a deep emergent crown of forking limbs, all lumpy with sky holes. Woody lianas hang in loops between the limbs, vines hang in clumps of different lengths (only a few reach the ground), leaf clumps sit in the forks and cocoa on the lower bole. The rune band sits on the solid bole above the fins. No more pillar with two flat plates and an even comb of vines. About 420,000 blocks on a 384-high world. The earlier recipe is kept under `retired`.
- The Walking Giant (mangrove master) is reworked: the root cathedral is bigger and uneven, some arches much higher than others, with a passage open on the rune side so the band shows from the front; a short leaning bole splits into four heavy, twisting leaders that fork into one broad, connected, low-domed canopy, lumpy with sky holes, one side reaching far out and lower, the biggest mass in the middle up to the build height. Drop roots leave the limbs at an angle, bow, thicken towards the ground and often split into two or three feet; some end in mid-air. No more flat discs on stalks with straight poles to the ground. About 570,000 blocks on a 384-high world. The earlier recipe is kept under `retired`.
- The White Grove (birch master) is now a European silver birch: one white trunk from the ground instead of seven stems splitting at the foot, with a dark, fissured foot (basalt streaks thinning out upwards) and a few dead stubs on the bare lower trunk; at about half height it forks into three steep leaders that fan out a little, and the tall, airy crown shows sky and hangs its branch ends down in curtains of different lengths. The rune sits higher on the white trunk, where it reads from the front. The earlier recipe is kept under `retired`.
- New piece `scaffold` in `masters.yml`: heavy limbs drawn as solid wood that fork again, each branch end carrying a cluster of overlapping crown domes.
- A master tree whose crown would exceed `master-trees.max-blocks` (a very tall world stretches it) is thinned with sky holes until it fits; its outline and height stay.
- Fire does not spread into big trees: colossal trees (5x5), world trees (10x10) and master trees burn none of their blocks, and fire does not spread into them or ignite there by spreading, lava or lightning. Lighting a fire there by hand (flint and steel, fire charge) still works; it just goes nowhere. Trees grown with coal are built without this protection, as they are already built without the other protection (CoreProtect logging); 10x10 world trees only grow with bone meal and master trees only through the admin menu, so they are always protected. Switch: `settings.fire-protect-big-trees` (on by default).
- Each protected tree publishes one Vystorm Core region (kind `tree`, the chunks of its real footprint, from its lowest root to its top) with the flag `fire` denied, the same flag name Vystorm Protect uses, at the lowest region priority: an area of a protection plugin that explicitly allows fire there decides instead. CustomTrees keeps the fire out itself, also without Vystorm Protect. A tree's protection ends when the tree is gone (none of the logs of its planted square is wood any more, checked after a timber fell and when such a log breaks) and with `/customtrees master remove`. Records of protected 5x5 and 10x10 trees are kept in `fire-trees.yml`.
- Trees that already stood before this version: master trees are protected at the next start (their records exist); 5x5 and 10x10 trees grown with an older version are not, because no record of them was kept. Trees that new chunks get from the world generator (wild forms) are not protected either.
- New config section `master-trees` and the switch `master-trees.enabled` (in `/vadmin features`); texts in all seven languages.

## 1.52.0-26.2 — unreleased (2026-11-28)

- Timber fells mangroves completely. Before, every felled mangrove left its whole cage of arching roots standing in the swamp (the roots counted as ground), the hanging propagules floated in the air under the removed crown, and vines hanging below the lowest log (which stands high on the roots) stayed. Now the roots go with the tree, together with the moss carpets lying on them, the hanging propagules and the vines below the trunk. On a test swamp every felled vanilla mangrove had kept all its roots (22 to 61 per tree) and left 5 to 16 floating propagules; now none are left.
- Only the tree's own roots go: a root belongs to the felled mangrove when it is closer (through roots) to its wood than to the wood of any other tree. Interlocked roots of the next mangrove stay with it, roots exactly in the middle stay too. Muddy mangrove roots are part of the swamp floor and always stay. A cut higher up the trunk (`trigger: percent`) keeps the stump and its roots.
- Waterlogged blocks the timber removes (mangrove roots and leaves in water) leave water behind instead of air.
- Replanting works for mangroves: the propagule goes down through the cleared roots, air and water to the swamp floor (it is placed in the water when the spot is under water). Before, the spot above the roots never took a propagule.
- Wild trees from settings: trees that replace generator trees in new chunks are now built by one tree generator from a new file, `forms.yml` in the plugin folder (written on the first start, with comments). A form describes a tree by settings, not by a fixed block list: trunk (height, width, lean, top forks), branches (count, start height, length, rise, sub-branches), crown pieces (blob, disc, tiers, cone, umbrella, weeping, pads) with sizes and raggedness, roots (buttress, or arching roots for mangroves), extras (vines, hanging propagules or pale moss, bee nests), the blocks, and limits (wood blocks, radius, height) that a tree never passes. Every size is rolled per tree from the world seed and the tree's position, so the same world always grows the same trees.
- All nine species now have 2 to 3 wild variants each, chosen by weight, with own weights per biome where it fits: oak (broad old oak, tall forest oak, low bushy oak), birch (slim, twin-stemmed, leaning), spruce (full, slender, wide tiered), jungle (broad, emergent, vine-draped), acacia (leaning, forked, flat-topped), dark oak (broad, tall, low spreading), mangrove (swamp, stilted, wide), cherry (spreading, weeping, tall), pale oak (crooked, tall, sprawling). The three forest forms of 1.51.0 (spruce, jungle, acacia) are now settings of the same generator. Before, only those three species got forest forms; oak, birch, dark oak, mangrove, cherry and pale oak got the sapling forms.
- The wood of a wild form never touches the wood of a neighbouring tree: a branch that would touch one simply ends there. Touching wood made two trees one for timber and for the next replacement.
- A replaced mangrove takes its own roots away with it (water stays where they stood in water) and the new one stands on its own arching roots that reach down to the swamp floor.
- `forms.yml` is checked when it is read: a broken setting is named with its path (for example `species.oak.variants.my-oak.trunk.height: min 9 is above max 5`), that variant falls back to the built-in default of the same name (or is left out when it is your own), and the console shows one line for it. A YAML syntax error keeps all built-in forms. `/customtrees reload` reads the file again. Copy a variant block under a new name to add your own. Forms whose blocks a server does not know (pale oak before Minecraft 1.21.4, poplar before 26.3) are left out on that server without an error. The forms are edited in the file; they are not in the settings menu.
- Poplar (Minecraft 26.3) is the tenth full species, with Vystorm Core 0.74.0 or newer (capability `tree-poplar`): generated poplars in new chunks are replaced by three wild variants of `forms.yml` with broad crowns that are a rhombus seen from above, like the poplars of the dappled forest (yellow, red with side crowns, tall orange) under the forest mix (new group `dappled-forest`: half stay vanilla, 4 blocks apart); timber fells and replants poplars; poplar saplings grow 2x2, 3x3 and 5x5 formations, hedges, the luminous tree and the 10x10 world tree (Core's column poplars and its poplar world tree); the 3x3 and 5x5 world forms have their own poplar shape (a tall, narrow column with short upswept limbs and a flame-shaped crown, one of the three leaf colours per tree); herbarium (seven poplar forms), tagged saplings and breeding, growth costs, shaking (all three leaf colours count as the crown), fire guard and the guide list it; texts in all languages. On a server without poplar blocks, or with a Core older than 0.74.0, poplar is simply not offered (one console line says why on a 26.3 server with an older Core); the minimum Core version is unchanged.
- Biomes of newer game versions in the forest-mix groups (dappled forest) are skipped without a warning on older servers.
- `/customtrees status` shows in the `CustomTrees forest:` line how many trees of each variant were built (`forms=`).
- Timber and the tree pass treat the shelf mushrooms of Minecraft 26.3 (on poplar trunks) as part of the tree.
- Big CustomTrees trees grown in the world form (3x3 and 5x5) could carry short pieces of wood inside the crown that touch the trunk only through leaves. They stayed hanging in the air after a fell (97 blocks of wood on one 5x5 mangrove) and kept the leaves around them. They now come down with the tree. This also applies to the world forms of the other species.
- Reworked wild variants: birches got a tall, airy crown with leaves hanging at its rim instead of a small lump on a pole (slim birch, twin birch, and a new leaning weeping birch with long hanging strands in place of the plain leaning one); the slender spruce on a 2x2 trunk has real whorls (it was a bare pole); a single-trunk broad jungle tree gets a round crown like vanilla's small jungle tree (the umbrella stays for 2x2 trunks); acacia pads are two layers thick; the low spreading dark oak has dense domes instead of thin pads; the tall pale oak has a big, deep crown; cherries have rounder, deeper crowns that hang a little at the rim.
- New settings for crown pieces in `forms.yml`: `radius-wide` (size on a 2x2 trunk), `sparse` (airy crowns), `taper` (how fast the layers of a disc or umbrella shrink), `width` (a piece only for single or 2x2 trunks), and `anchor: trunk` with `from` for any shape (a crown piece part-way up the trunk). New crown shapes: `dome` (mushroom cap with walls), `hat` (fungus hat) and `diamond` (rhombus seen from above, pointed at top and bottom).
- The tree pass in new chunks never builds over, clears or removes what it built a moment earlier, and never builds over the wood of another tree. In a dense bamboo jungle the removal of a later tree took leaves of a neighbouring new tree whose trunk stood in a chunk the pass could no longer see, and the sapling-form fallback could clear such leaves too; the rest of that crown then hung without wood (11 leaves in the test area).
- A replaced tree also takes the leaves that stayed for a neighbour but reach that neighbour's wood only through leaves that just went (they hung alone and would decay; 10 birch leaves in one test area, also with 1.51.0).
- Timber takes the cap blocks of huge mushrooms and Nether fungi that touch the rest of the cap only at an edge or a corner (a fungus hat widens in steps, a mushroom cap's walls meet its top diagonally); they stayed floating after a fell (9 wart blocks on one crimson fungus). This also helps with vanilla's fungi.
- Huge mushrooms and Nether fungi from the same generator: red mushrooms (round cap, tall cap, bent cap), brown mushrooms (flat cap, wide two-layer cap, tiered cap), crimson fungi (hat, tall, forked) and warped fungi (hat, tall, flat), with stems, caps or wart hats, shroomlights under the hats, weeping vines under crimson hats and twisting vines on warped ones. They replace part of the generated ones in new chunks (mushroom fields, dark forests, crimson and warped forests) under the same forest-mix share and spacing as trees; only the replaced mushroom or fungus goes (its stem, its own cap blocks, shroomlights and vines), never a neighbour's cap. When no variant has room, the original is put back unchanged. The Nether pass runs in Nether worlds of the enabled worlds and touches nothing but fungi; it needs `forest-mix.natural-forms: true`.
- Huge mushroom blocks get the outer skin only where they face outwards (pores inside and on stem ends), as vanilla shapes them.
- Bone meal on a single red or brown mushroom, crimson or warped fungus grows a wild variant instead of vanilla's shape (needs `custom-player-grown-trees` and `customtrees.grow`). The growth event keeps working for protection plugins: they see the new blocks and can refuse them. When no variant has room, vanilla's shape grows. The 10x10 world tree of mushrooms and fungi is unchanged.
- Azalea trees: three wild variants (bent, round, forked) of oak wood with azalea and flowering azalea leaves. Generated azalea trees over lush caves are replaced like other trees (before, they were always left vanilla); the rooted dirt column and the hanging roots below stay, so the trees still mark the cave.
- Azalea trees for players: an azalea or flowering azalea bush counts as the sapling. Bone meal grows a wild azalea variant (a flowering bush gives a tree with more than half of its leaves flowering) without rooted dirt under it. Only single trees: the formation code (2x2, 3x3, 5x5, 10x10) works with sapling species, and an azalea bush is none.
- Timber replants a felled azalea tree with an azalea bush (a flowering one when the crown flowered a lot) instead of an oak sapling; it tells an azalea from a neighbouring oak by the leaves of the felled crown.
- Herbarium: the azalea tree is a new form (84 forms in all); `/customtrees next azalea` explains how to grow it. The herbarium chest has room for twelve trees.
- A single mushroom or fungus a player bone-meals grows a wild variant (it used to take the 1x1 shape of the world-tree growth); the herbarium still counts it as the 1x1 form.

## 1.51.0-26.2 — unreleased (2026-11-28)

- Forest mix: new chunks keep part of the world generator's own trees, so a forest reads as Minecraft first with CustomTrees trees among the vanilla ones. Before, every generated tree was swapped. Share of trees that stay vanilla, per biome group: jungle 80 %, bamboo jungle 85 %, taiga and snowy taiga 60 %, old growth taigas 60 %, forest, flower forest, birch forests and dark forest 50 %, every other biome 40 %. Set them under `forest-mix` (`vanilla-percent`, 0 = replace all as before, 100 = keep all), also in `/vadmin config`.
- `settings.replacement-chance` and a biome profile's `replacement-chance` still count: they apply to the trees the mix does not keep.
- Replaced trees are spread out: `min-spacing` per group (jungle 10 blocks, bamboo jungle 12, taiga 6, old growth taiga 8, forests 5, dark forest 6). A tree closer than that to another replaced tree stays vanilla, so the custom trees never stand in clumps.
- A replaced tree now takes only itself away: its own logs, the leaves that are closer to its own wood than to a neighbour's, and what hangs on them (vines, cocoa, hanging moss, propagules, snow). Before, every log and leaf within up to 18 blocks of the trunk was cleared, so in a dense forest one replacement also cut down its neighbours and left leaves without wood that then decayed. In a taiga test area with 219 trees, 1.50.0 left 105 standing and 108 leaves without wood; 1.51.0 has 217 (136 untouched vanilla, 81 replaced) and no leaf without wood.
- Spruces, jungle trees and acacias that replace generator trees get forms made for the forest (`forest-mix.natural-forms`, default on): a full spruce with round whorls down to near the ground instead of a tall bare pole with a small top, a jungle tree with a broad flat crown and two to four short branches instead of a mass of sideways logs (a 1x1 jungle tree had about 290 logs, 260 of them sideways; now 10 to 20, at most 4 sideways), an acacia that leans with upright logs and carries flat pads (was about 450 logs). A vanilla 2x2 spruce or jungle trunk stays a 2x2 trunk. Trees grown from saplings keep their shapes. `natural-forms: false` gives the sapling forms again.
- Ground cover: new chunks get a few bushes and hedges on the forest floor, built only from vanilla blocks. Kinds: bushes (one log with a leaf blob, like a vanilla jungle bush), low leaf clumps over a log hidden in the ground, hedges (short irregular runs of leaves, 2 to 6 blocks long and 1 to 2 high, following the terrain, thicker at forest edges and clearings than under a closed crown), sweet berry bushes and dead bushes. Shipped per biome: forest (oak), flower forest (azalea with flowering azalea leaves), birch forests (birch), dark forest (dark oak), taiga and snowy taiga (spruce), old growth taigas (spruce and sweet berries), savanna (acacia and dead bushes), sparse jungle (jungle hedges), plains (oak hedges). Jungles get no bushes and taigas no sweet berries: vanilla already places those there.
- Ground cover never goes into protected Core regions or into chunks a player touched, never next to paths, planks, cobblestone, farmland or other built blocks (villages, structures) and never over tall plants. In snowy biomes it gets snow on top where the generator laid snow. Bush leaves stay while their log stays and decay like vanilla leaves when it is gone.
- New section `ground-cover`: `enabled`, `hedges`, `density-percent` (all densities at once, 0 to 400) and per group the spots per chunk of each kind (`per-chunk`, 0 to 8).
- Timber: a bush (fewer than 3 logs standing on the ground) is no tree: chopping it breaks only the chopped block, as in vanilla. This also covers vanilla jungle bushes.
- New switches in `/vadmin features`, seven languages: Forest mix (`forest-mix.enabled`), Ground cover (`ground-cover.enabled`), Ground cover: hedges (`ground-cover.hedges`).
- `/customtrees status` has a new line `CustomTrees forest:` with the replaced and kept trees, the trees kept by spacing, the forest forms built, the ground cover placed per kind and the server-thread time per new chunk.
- Updating from an older version: on the first start the plugin appends the `forest-mix` and `ground-cover` sections (with their comments) to your `config.yml`. Nothing you set is changed; your old file is kept once as `config.yml.before-1.51.0`. The console says what the new sections do and which of your own values (replacement chance, biome profiles) still count.
- Still requires Vystorm Core 0.65.0 or newer.

## 1.50.0-26.2 — unreleased (2026-11-27)

- The planting helper menu (`/vmenu` → Building, or `/customtrees plant`) has a new tab **Sapling**. Choose a crown form (random, open-grown, forest, windswept, ancient) and a growth size (normal, medium, giant, colossal), hold one plain sapling in your main hand and press **Make sapling**. It does exactly what `/customtrees sapling <form> <size>` does, with the same permission (`customtrees.grow`), the same switch (`crown-choice.enabled`) and the same messages. The choice is remembered until the player leaves.
- The same tab has a **Breed saplings** button that runs `/customtrees breed` on the tagged saplings in both hands (permission `customtrees.breed`, switch `breeding.enabled`, game mode and cooldown as before). The buttons are only shown to players who may use them.
- Without Vystorm Screens the chest menu gets a fifth row with the same parts: crown form and growth size (click for the next one, right-click to go back), Make sapling and Breed saplings. Players without either permission see the old four-row chest.
- `/customtrees prune` stays a command: it works on the leaves of a grown garden tree you look at, and an open menu covers what you look at.
- Timber: a felled tree now falls more slowly and with more weight. It hangs for a moment, then comes down ever faster. A full fall of a tree 12 blocks tall takes 3.5 seconds instead of 2; taller trees take longer and smaller ones a little less (about 2.8 s for 5 blocks, 3.2 s for 10, 4.5 s for 20, 4.9 s for 30 and more). New setting `timber.fall.duration-ticks` (default 70, 10 to 200) replaces `fall-ticks`. An old `fall-ticks` that you changed from 40 is still used while `duration-ticks` stays at 70.
- Timber: you can now fell several trees at the same time. Before, a second tree chopped while the first was still falling did not fall at all (only its log broke). Now every chop starts its own fall, with its own drops, tool wear and protection checks. When two crowns touch, each leaf belongs to one tree only, so nothing drops twice. A log of a tree that is already coming down just breaks.
- The limit on animated falls counts per player. New setting `timber.performance.max-falling-trees-per-player` (default 6, 1 to 64): trees one player can have falling with animation at the same time. His next tree is not refused: it comes down straight without animation and he sees a short note about his own trees. One busy player never pushes anyone else to the straight fall; every player has his own 6.
- New setting `timber.performance.max-falling-trees-total` (default 128, 1 to 512) is only a safety net for the whole server against a lag spike: all players' animated falls together. It is set high so it does not bite on a full server (20 players with 6 trees each are 120). Over it, trees also come down straight.
- These replace `falls-per-world` and `falls-per-player`; old values other than 4 and 1 keep working as extra caps per world and per player, with the same straight-down fallback (an old `falls-per-player` counts when it is lower than the new per-player setting). Test builds of 1.50.0 had one server-wide `max-falling-trees` with 32: a 32 left in a config.yml is ignored, any other value you set there is used as the total while `max-falling-trees-total` stays at 128.
- Timber costs much less for big trees (2x2 spruces, jungle and dark oaks, the plugin's own big trees). Before, every block display of a falling tree was updated every second tick, so a giant spruce sent each nearby player about 200 packets per tick for the whole fall. Now the server sends a few keyframes per fall and the players' game moves the tree smoothly between them, so the server work and the packets drop by about 10x (giant spruce: 196 -> 13 display packets per tick per player; 2x2 cherry: 189 -> 18). The curve of the fall stays the same (within 2 degrees).
- Big trees need fewer displays: blocks hidden inside the tree get none. Over `fall.max-displays` only full 2x2x2 cubes of the same block are merged into one bigger block, then vines and some leaves are left out of the animation (they still drop). Before, merged cubes could show a block where there was none.
- A big tree now appears as displays over a few ticks (new setting `timber.performance.displays-per-tick`, default 150), and its real blocks go in the same tick as their displays, so there is no tick that spawns hundreds of displays at once.
- New setting `timber.performance.max-ms-per-tick` (default 4, 1 to 50): the server-thread time the timber may use per tick, for chunk snapshots, protection checks, block removal and displays together. When it is used up the rest waits for the next tick, so a big tree starts to fall a few ticks later instead of the server lagging. The fall plan (keyframes, hidden blocks, merging) is worked out on a worker thread, like the tree search already was. A log's drops are asked once per tree and block type instead of once per log, and big crowns ask the loot of at most 600 leaves (scaled up) instead of 2000. Saving the regrowth list (regrowth.yml) now happens on a worker thread: it cost about 30 to 45 ms in the tick a big tree landed.
- `timber.performance.blocks-per-tick` now defaults to 500 (was 1500, about 15 ms per tick for a giant). A config.yml with exactly 1500 is read as the new default.
- New setting `timber.fall.view-distance` (default 80, 0 to 256): only players within this many blocks of the stump are sent the falling tree; players farther away see it vanish and the items land. 0 = everyone the server sends entities to (usually 128 blocks).
- New setting `timber.fall.max-tree-blocks` (default 8000, 0 = no limit): bigger trees come down straight instead of falling, with a short note.
- The animated-fall limits now count tree units instead of trees: an ordinary tree is 1 unit, a big tree 1 unit per 100 displays (a giant with 400 displays counts 4 of the 6 per player). A player's first tree always falls with animation, however big.
- `/customtrees status` also shows what the last fell cost on the server thread (chop, animation ticks, landing, display updates) and why the last tree was refused.
- `/customtrees status` shows `animated=N/128 total`, the per-player limit, `straight-over-cap` (with how many of those hit a player's own limit) and `falling-per-player=` with the online players that have trees falling right now.
- Timber: each player can switch the whole-tree felling for themselves with the new command `/customtrees timber on|off|fall|drop|server` (permission `customtrees.timber`), the same setting as `/vsettings` → Timber: `off` = only the chopped log breaks, like vanilla; `fall` = whole tree with the fall animation; `drop` = whole tree straight down without animation; `server` = the server's mode. Without a word the command shows your current choice. The server stays above it: timber switched off, no permission, a tree type set to `disabled` or `player-choice: false` cannot be overruled by a player. With several players at one tree, the player who breaks the log decides.
- Timber: a felled tree takes only its own leaves. Before, a tree grown or generated by CustomTrees took every leaf of its kind within 12 blocks through the crown, so in a dense forest the neighbouring trees lost most of their leaves and stood there as bare trunks. Now a leaf goes with the felled tree only when it is closer (through leaves) to that tree's wood than to any other tree's wood; leaves exactly in the middle stay with the neighbour. In a test forest four fells took 179 leaves of two neighbouring spruces before and none now.
- Timber: snow lying on a block the tree loses is taken away with it (also a stack of layers, and snow another plugin laid on the crown during the fall), so no snow is left hanging in the air where the tree stood.
- Trees replaced in new chunks: snow the world generator laid on the old tree (snowy taiga, cold mountains) is now cleared together with the old tree. Before, it stayed in the air in rings where the old crown was and filled gaps into the new trunk (70 floating snow layers in one snowy taiga test area before, 0 now). The new crown gets a thin layer of snow on top instead, as the world generator would have laid.
- Trees replaced in new chunks: a vanilla jungle bush (one log under leaves) and the stump of a fallen tree are no longer turned into full trees. Before, every bush of a jungle became a big custom jungle tree, so jungles turned into one solid mass of trees (123 replaced trees in a bamboo jungle test area before, 82 now).
- Timber: falling-tree displays are always removed when a fall ends, also when the chunk of the stump is not tracked by the server at that moment. A fall that fails for any reason now lands at once (or is ended and its displays removed) instead of stopping all falls, and when the player who felled a tree leaves, his trees land at once.
- New admin command `/customtrees repair [radius|loaded] [apply]` (permission `customtrees.admin`) for worlds that already have such damage. It checks loaded chunks only: a radius around you (default 64, up to 1024) or `loaded` for every loaded chunk of every world (from the console). It counts snow layers floating in the air, snow layers inside tree trunks and leftover fall displays; with `apply` at the end it removes the floating snow, fills the trunk gaps with the trunk's wood and removes the displays. Leaves that are already gone cannot be grown back. The result is also written to the server log when the command came from a remote console.
- Texts in all seven languages. Still requires Vystorm Core 0.65.0 or newer.

## 1.49.0-26.2 — 2026-11-24

- 3x3 giants and 5x5 colossi of all nine tree species can now grow in a second shape, the world form: the shape of the species' 10x10 world tree, grown again at the size of the square. The spruce gets drooping tiers of branches and a narrow spire, the oak a low broad dome, the birch a cluster of white stems, the dark oak hanging prop roots. The usual shapes stay; by default about half of the giants and colossi get the world form.
- Which square gets which shape depends on where it stands. The same square at the same spot always grows the same tree, and neighbouring squares differ, so a planted grove mixes both shapes.
- New settings `settings.giant-world-form-percent` and `settings.colossal-world-form-percent` (default 50, 0 to 100), also in the settings menu and `/vadmin config`. 0 keeps only the usual shapes, exactly as before; 100 grows only world forms. A config.yml without these keys uses 50.
- A world form follows the same rules as the usual giants: its height stays within `giant-min-height`/`giant-max-height` (`colossal-*` for 5x5) plus the species bonus, it only fills free blocks, and claim plugins can refuse it through the usual grow event. Its crown keeps the world tree's proportions and can reach a few blocks past the crown radius setting; the sneak preview checks that wider area.
- A biome profile or a tagged sapling with a fixed crown form keeps the usual shapes. 1x1 and 2x2 trees and the 10x10 world trees are unchanged.
- Timber fells world forms like other giants. Forest regrowth now replants the whole 3x3 or 5x5 square when roots spread on the lowest log layer of the felled tree. Before, such trees got one sapling or none; this also applies to the usual giants with a root flare.
- Herbarium: a world form counts as the giant or colossus of its species, so the number of forms stays 83.
- Pale oaks can now carry creaking hearts in their trunk, as in vanilla pale gardens. A heart lets a creaking appear near that tree at night. This also happens when the tree stands next to a player's build, so think about it before you plant pale oaks in a town.
- How many: at most one heart per block of trunk width, so a single trunk has at most 1, a 2x2 tree 2, a 3x3 giant 3, a 5x5 colossus 5 and a 10x10 world tree 10. Each possible heart is rolled on its own, by default with 1 %. Most pale oaks therefore have no heart.
- This covers every pale oak CustomTrees grows or generates: single trees, 2x2 trees, giants, colossi, world forms, world trees and the trees in new chunks. A pale oak that the plugin leaves to vanilla (for example with `custom-player-grown-trees: false`) gets its hearts in the same way.
- A heart replaces a log that has pale oak logs directly above and below it, at least two rows above the ground, on the outside of the trunk where it can be seen. It is a natural heart like the ones vanilla generates: it sleeps by day, wakes at night and drops resin as usual. Claim plugins see the hearts in the normal grow event together with the tree.
- New settings: `settings.pale-oak-hearts` (on/off, also in `/vadmin features`), `settings.pale-oak-hearts-in-planted-trees` (default on; off = only trees in new chunks get hearts), `settings.pale-oak-heart-planted-percent` and `settings.pale-oak-heart-generated-percent` (default 1, 0 to 100, decimals allowed). To have no hearts from CustomTrees at all, set `pale-oak-hearts: false`.
- When the plugin replaces a vanilla pale oak in a new chunk, the vanilla heart is now taken out with the old trunk and put into the new tree (one heart, if its trunk has a place for it). Before, the heart stayed behind in the air.
- Timber fells a pale oak with a heart completely, heart included. Before, a heart split the trunk and the part above it stayed standing in the air. This also fixes vanilla pale oaks with a heart.
- Jungle trees of every size can now carry cocoa pods on the lower trunk, also giants, colossi, world forms and world trees. By default 20 % of the jungle trees get cocoa, as in vanilla; such a tree has a pod on about every fourth open side of its lowest logs, at most 4 pods per block of trunk width. The pods face the trunk and have a random age.
- New settings: `settings.jungle-cocoa` (on/off, also in `/vadmin features`), `settings.jungle-cocoa-percent` (default 20) and `settings.jungle-cocoa-max-per-width` (default 4, 1 to 16; in `/vadmin config`). With `jungle-cocoa-percent: 0` jungle trees grow without cocoa. With `jungle-cocoa: false` you get the cocoa of 1.48 back (only on some single and 2x2 jungle trees).
- A config.yml without the new keys uses the defaults above.
- Still requires Vystorm Core 0.65.0 or newer.

## 1.48.0-26.2 — 2026-11-22

- Two new rankings in the namespace `trees`: `trees:herbarium`, the players with the most forms in their herbarium, and `trees:giants`, the players who grew the most giant (3x3), colossal (5x5) and world trees (10x10). Vystorm Boards shows them on a board with `{type: top, source: "trees:giants", rows: 10}`, and the same values are placeholders, for example `%vystorm_trees_top_herbarium_1_name%` and `%vystorm_trees_rank_giants%`. Only names and numbers are shown, never positions.
- `trees:herbarium` is read from `herbarium.yml`, so offline players are listed from the first start. `trees:giants` is a new count per player: counting starts with this update, so the list is empty until players grow giant trees. It is saved in `herbarium.yml` as `giants` next to each player, together with the herbarium (at most once a minute and on shutdown). Older versions ignore it and keep the herbarium as before; the format number is unchanged.
- Showing the rankings on a board needs Vystorm Core 0.67.0 or newer and Vystorm Boards 1.21.0 or newer. The plugin itself still runs with Vystorm Core 0.65.0 or newer; with an older Core it offers no rankings and everything else works as before.
- New switch `rankings.enabled`, on by default and listed in `/vadmin features` as "Rankings" in seven languages. Off, or with `trees.enabled` off, no ranking is offered; with `herbarium.enabled` off only `trees:herbarium` is removed. Changes apply at once without a restart. Giant trees are counted while the switch is off too, so the ranking is complete when you turn it on.

## 1.47.2-26.2 — 2026-11-20

- New setting `settings.garden-max-trees` (default 128, as before; 16 to 1,024): how many garden trees the whole server keeps for `/customtrees prune`. `/customtrees status` shows how many are used ("gardens: trees=97/128"), and when all are taken the console says so once instead of silently not registering new trees.
- Fixed: when `garden-trees.properties` would have grown past its 8 MB limit (about 75 giant trees with 512 stored leaves each), pruning and leaf regrowth stopped for every garden tree until the next restart. Now only the new tree is not registered; all existing garden trees keep working, and the console says so once.
- Going back to an older version: older versions read at most 128 garden trees. With more, they leave `garden-trees.properties` untouched and switch pruning off. If you may need to go back, keep the setting at 128; at 128 the file stays readable for older versions.

## 1.47.1-26.2 — 2026-11-20

- Fixed: a `config.yml` with a YAML mistake no longer resets the settings on `/customtrees reload`, and the settings menu no longer saves over it. The file is left as it is, the console and the reload answer name the line and column of the mistake, and the last working settings stay active (at start: the default settings).
- Fixed: `regrowth.yml` and `fruittrees.yml` with a YAML mistake are copied to `<name>.broken-<date-time>` before the plugin writes them again, so pending regrowth and fruit trees are never lost to a typo.
- `/vadmin features` names every switch of the plugin in seven languages ("Luminous trees", "Giant trees grow by themselves", "Forest regrowth") instead of the key path ("Settings › Glowstone growth"). Switches that had a name in `/vadmin config` (the growth switches under `settings.`, world trees and others) had lost it there as well; they show a name again.
- A feature that needs another switch now names it in full: "This needs “Timber” (timber.enabled), which is switched off on this server." Before, the message only gave the key. A language file already on your server keeps its own text.
- README: the supported servers are written as tested: Paper and Purpur 26.2, Paper 1.20.6 and Spigot 26.2. An outdated block from 1.40.0 that asked for Vystorm Core 0.51.0 is gone.

## 1.47.0-26.2 — 2026-11-18

- Requires Vystorm Core 0.65.0 or newer. Update Core before you update this plugin.
- Every feature can now be switched on and off in `config.yml`. The new keys are added to your existing `config.yml` with their comments and keep today's behaviour. Each switch is listed in Core's `/vadmin features` with a one-line description in seven languages and applies at once, without a restart (only `tutorial.enabled` needs one).
  - The whole plugin: `trees.enabled`. Off: saplings, mushrooms and fungi grow as in vanilla, new chunks keep their vanilla trees and no CustomTrees feature acts; `/customtrees status` and `reload` still work.
  - New switches: `crown-choice.enabled` (`/customtrees sapling`), `garden.enabled` (pruning; pruned leaves wait while it is off), `preview.enabled` (the sneak + right-click preview), `guide.enabled` (`/customtrees`, `/customtrees guide` and the web guide), `settings.biome-profiles` (off: the `biome-profiles` section is ignored), `tutorial.enabled` (needs a restart).
  - Keys that already existed keep their names and are now listed as switches too: the growth switches `settings.custom-player-grown-trees`, `settings.connected-shrubs-and-hedges`, `settings.mixed-hedges`, `settings.giant-3x3-saplings`, `settings.natural-3x3-growth`, `settings.bonemeal-3x3-growth`, `settings.colossal-5x5-saplings`, `settings.natural-5x5-growth`, `settings.bonemeal-5x5-growth`, `settings.glowstone-growth`, `settings.coal-growth`, and `settings.replace-generated-trees`, `settings.spruce-ground`, `settings.spruce-snow`, `settings.fire-protect-trunks`, `settings.fire-protect-crowns`, `shaking.golden-apples`, `timber.replant`, `timber.player-choice`, plus the `enabled` keys of world trees, shaking, herbarium, planting helper, timber, regrowth, fruit trees and breeding.
- A switched-off feature answers one shared message, "This feature is switched off on this server.", its subcommands are hidden from help and tab completion and its menu entries disappear. A feature that needs another switch (regrowth needs timber, everything needs `trees.enabled`) names it. Regrowth now also waits while `regrowth.enabled` is off instead of planting saplings that were already queued.
- Tab completion and help follow a switch at once, without registering the command again.
- Placeholders: the plugin registers its values with Vystorm Core under the namespace `trees`: herbarium forms found, total, rank name and id, forms to the next rank, top list places, keepers, the breeding cooldown and the grown counters. Examples: `%vystorm_trees_herbarium_found%` (forms the player found) and `{trees:herbarium_top:1:name}` (the collector on place 1). `/vadmin placeholders trees` lists them. A value of a switched-off feature is empty.
- The off messages of the herbarium, the planting helper and breeding are now the shared message.
- README: seven languages instead of three, and the Spigot and CraftBukkit 26.2 and 26.3 start test of 1.40.0 named in the requirements instead of "plain Spigot is not supported".

## 1.46.0-26.2 — 2026-11-17

- Requires Vystorm Core 0.64.0 or newer. Update Core before you update this plugin.
- The order in which Vystorm plugins react to the same event is now set in one place, Vystorm Core (`event-order` in Core's `config.yml`). The fire protection for trees (burning, ignition and fire spread) now denies before other plugins act.
- License: GPL-3.0 from this version. Earlier versions stay under the MIT License.

## 1.45.1-26.2 — 2026-11-16

- Lighter on the server: the garden-tree regrowth check (once per second) now skips every tree that has no pruned leaves waiting, instead of looking up its owner, permissions and root block each time. Behaviour is unchanged.

## 1.45.0-26.2 — 2026-11-15

- Rebuilt the Herbarium collection browser and planting helper as Core Panels, with plant selection, collection progress, and square/hedge tabs.
- Both original chest menus remain as fallbacks when Panels are unavailable. There are no item-transfer chest menus in CustomTrees.
- Panel actions recheck current permissions and feature settings; all panel labels are available in all seven bundled languages.

## 1.44.1-26.2 — 2026-11-14

- Fixed: On Spigot, the rollback notice of the settings editor (shown when an invalid value is reset) could not be sent. It now works on Spigot too.

## 1.44.0-26.2 — 2026-11-12

- Fruit trees: right-click a sapling with an apple, sweet berries, glow berries or cocoa beans to make it a fruit sapling. The tree that grows from it bears that fruit – ripe fruit hangs visibly under the leaves and is picked by right-clicking the leaves with an empty hand. One more fruit ripens every 15 minutes, up to 6 (`fruit-trees.*`, also in the first-run setup). Permission `customtrees.fruit`.

## 1.43.0-26.2 — 2026-11-11

- Forest regrowth: a wild tree felled with timber that you did not replant grows back by itself. After 20 minutes (configurable) saplings of the same wood appear where the trunk stood – one or 2x2 for small trees, a 3x3 or 5x5 square for giants and colossi, so they grow back to their old size. Only free, plantable spots are used; pending plantings survive restarts. Settings under `regrowth`, also in the first-run setup.

## 1.42.0-26.2 — 2026-11-10

- First-run setup: when the plugin is installed for the first time, admins answer a few questions or take the recommended settings, with a preview before anything is saved (needs Vystorm Core 0.54.0 or newer).
- All settings, including extra configuration files, appear in Core's new `/vadmin config` menu.

## 1.41.1-26.2 — 2026-11-08

- Fixed timber reporting "tree too big" for wide trees such as acacias and grown giant trees. The first, cheap scan uses a 12-block radius; a branch beyond it now triggers a second scan up to `detection.max-radius` (default 64) instead of rejecting the tree. Only trees beyond the configured limits are refused.
- A refused timber fell never blocks the normal block break: the chopped log always breaks as usual, only the automatic felling is skipped.
- Added scanner tests for every vanilla wood type and for wide acacia branches.

## 1.41.0-26.2 — 2026-11-07

- Added sapling breeding. Create two same-species growth-profile saplings with `/customtrees sapling <form> <size>`, hold exactly one in each hand, then use `/customtrees breed`. Both parents are consumed and one offspring replaces the main-hand parent. The offspring independently inherits a crown form and growth class from its parents; its generation is shown in the lore.
- Added all seven languages, persistent progress, permission checks and focused regression tests. Existing Spigot/CraftBukkit and Paper paths remain supported.
- See `FEATURE_VALIDATION.md` for the tested build and native server flows.

## 1.40.0-26.2 - Spigot / CraftBukkit compatibility

- Native block-replacement checks and Bukkit-compatible durability/menu feedback through Core.
- Requires Core 0.51.0 or newer.
- Existing configuration, player data and language files remain compatible.

## 1.39.0-26.2 (2026-11-06)

- Add complete French (`fr`), Brazilian Portuguese (`pt_br`), Italian (`it`) and Russian (`ru`) language bundles. Minecraft client locales and the Core language selector choose them automatically.
- Include translated tutorials in all four languages.
- Validate packaged language keys, placeholders, formatting and tutorial coverage in server-loader tests.

## 1.38.0-26.2 (2026-11-05)

- Add `/customtrees plant status`: show the selected square or hedge, required total plant count, remaining selection time and repeat mode without renewing or consuming it. Includes localized messages and command completion.

## 1.37.0-26.2 (2026-11-03)

- Runs on Paper 1.20.6 – 26.x; emits Java 21 bytecode and declares API 1.20.6.
- Uses Vystorm Core 0.48.0 compatibility helpers (new minimum) for optional materials and inventory views. Biome keys use the stable Keyed interface.
- Isolates hanging-moss block data in a separately compiled, feature-detected adapter. On 1.20.6, pale oak and newer vegetation are unavailable; pale-oak loot and collection goals are omitted (76 attainable herbarium forms), while stored entries are preserved. Existing menus and other tree features remain available.
- Adds offline `compat1206` and old-API runtime regression tests to `check`.

## 1.36.0-26.2 (2026-11-03)

- Add hedge planting templates: choose a 4, 8 or 16-sapling row in the planting menu, or use `/customtrees plant hedge<N>` for lengths 4-32. Rows extend forward from the first sapling, consume plain saplings from inventory and reuse the placement-event rollback path. Mushrooms and fungi are excluded; no chunks are loaded.
- Add `planting-helper.max-hedge-length` (default 16; below 4 disables rows) with localized Core config-editor labels. Existing timeout, keep-active and permission settings apply. English, German and Simplified Chinese messages included.

## 1.35.0-26.2 (2026-11-02)

- New: `/customtrees next [plant]` suggests an uncollected herbarium form, preferring the fewest plants, and explains the formation and growth trigger. Filter by a plant ID using tab completion, or click a species in any herbarium for a task for your own collection. Uses `customtrees.herbarium`; English, German and Simplified Chinese messages and command help included. Suggestions are read-only and remain subject to server growth settings.

## 1.34.0-26.2 (unreleased)

- New: **replanting after the timber**. When a small tree (single or 2x2 trunk) comes down, a fitting sapling, mangrove propagule or Nether fungus is planted where its trunk stood, four for a 2x2 trunk, as long as the ground fits. The saplings come from the felled tree's own drops first, then from the player's inventory (creative: free); with too few, nothing is planted. Each sapling fires a `TimberReplantEvent` (a `BlockPlaceEvent`), so claim plugins can refuse it (the whole replanting is then taken back) and CoreProtect logs it. Setting `timber.replant` (default on, label in `/vadmin config CustomTrees`); `/customtrees status` counts replanted trees.

- Fixed: the one-time pass over newly generated chunks cut apart the world trees and 5x5 giant trees of Vystorm Strata worlds (it replaced the part of a tree inside one chunk). Worlds whose generator comes from a plugin in `settings.skip-generator-plugins` (default: `VystormStrata`) are now skipped by that pass; their generator places its own trees.

## 1.33.0-26.2 (2026-10-31)

Needs Vystorm Core 0.45.0.

- New: **built-in timber**. Chop a log with an axe and the whole tree comes down. This works for natural trees and every CustomTrees tree, from shrubs to 10x10 world trees, huge mushrooms and Nether fungi.
  - Two modes (`timber.mode`): `fall` is a real tree fall. Block displays topple away from the player around the stump, the arc stops at terrain, and on impact the tree breaks into items with particles and sound. `drop` breaks the tree from the bottom up, with the items landing underneath.
  - Two triggers (`timber.trigger`): `first-log`, or `percent`, where the tree falls once `trunk-percent` (default 80) of the trunk cross-section is cut. The action bar shows "Trunk 3/8" and the stump stays.
  - Options: sneaking rule, axe requirement, allowed worlds, personal on/off and mode in `/vsettings` (`player-choice`), and a mode or `disabled` per tree size (`tree-types.small|giant|colossal|world`).
- Player builds are never felled. Logs next to non-natural blocks, lying trunks, trunks not standing on natural ground and log structures without natural leaves are refused. With CoreProtect, logs a player placed are refused too. `detection.only-generated-trees` limits the timber to trees CustomTrees grew or generated.
- Tool wear per log (`tool.durability-per-log`, Unbreaking applies) and `tool.spare-tool`, which skips the fell when the axe would break. Leaves drop like vanilla with the tool used (Fortune, Silk Touch). Drops are merged into full stacks, and `drops.into-inventory` is optional.
- Every block fires a `TimberBreakEvent` (a `BlockBreakEvent`) first, so claim plugins can refuse it and CoreProtect logs it. If one log is refused, the tree stays standing. Vystorm Core regions of the kinds in `protected-region-kinds` are never touched (region flag `timber` overrides this).
- While SmoothTimber or another timber plugin is installed, the built-in timber pauses itself with a console warning (`other-timber-plugins: pause`, or `run-both`).
- Performance: chunk snapshots are captured over a few ticks and the tree is scanned off-thread. Checks and block changes are budgeted per tick, each tree has block, radius and height limits, and fells are capped per world and per player. Display entities are capped per tree (larger trees use merged cubes), are non-persistent and tagged, and are removed on finish, chunk unload, plugin disable and entity load.
- New permission `customtrees.timber` (default: everyone). `/customtrees status` has a timber line, and all `timber.*` settings have English and German labels and choices in `/vadmin config CustomTrees`. The tutorial has a timber page.
- Simplified Chinese (zh_cn) translation.
- `/customtrees` now runs through Vystorm Core's command system: subcommands, help, tab completion and error messages in the player's language (`/customtrees setzling`, `/customtrees pflanzen aus`, `/customtrees 植物图鉴 排行榜` work next to the English names for everyone), a clickable `/customtrees help` (`hilfe`, `帮助`), a "did you mean" for typos and an entry in `/vhelp`. New localized root commands `/baumgarten` (German) and `/自定义树木` (Chinese) from the language files (`commands.customtrees.*`); which languages are active is set server-wide in Core (`commands.localized-aliases`). `/customtrees` and `/customtrees web` stay, all English subcommands and arguments work as before. The command is no longer declared in plugin.yml; without Core 0.45.0 the log says so and the command is missing.

## 1.32.0-26.2 (2026-10-30)

- New: **Herbarium**, a tree collection for every player. Each tree and fungus form a player grows themselves is recorded: the nine species as single tree/shrub, 2x2, 3x3 giant, 5x5 colossus, hedge, luminous tree and 10x10 world tree, plus red/brown mushrooms and crimson/warped fungi at 1x1, 2x2, 3x3, 5x5 and 10x10 (83 forms). Seven ranks from Sprout to Keeper of Yggdrasil; a new form gives a chat line with a clickable `[Herbarium]` button, a new rank a sound and (optionally) a server-wide announcement. `/customtrees herbarium [player|top]`, entry in `/vmenu` (Character) and, with Vystorm Core 0.43.0, "Herbarium of <player>" in Core's player menu (sneak-right-click a player). The chest menu shows rank, progress, every plant with found/missing forms and the top foresters. Permission `customtrees.herbarium` (default: everyone). Settings `herbarium.enabled`, `announce-ranks` and optional console `rank-commands` per rank (empty by default). Data in `plugins/CustomTrees/herbarium.yml` (atomic writes once a minute and on shutdown; an unreadable file is moved aside, never overwritten). Natural growth without a player is not counted.
- New: **Planting helper**. Pick a square (2x2, 3x3, 5x5 or 10x10) in `/vmenu` (Building) or with `/customtrees plant <size>`, then place one sapling, propagule, mushroom or fungus: the whole square is planted from the inventory, starting at the placed plant and growing forward and to the right. All spots must be free with fitting ground, otherwise nothing else is planted and the blocked spots are shown with red particles. Every plant fires a normal block-place event, so claim plugins and CoreProtect see it; one refusal undoes the whole square. Creative needs no items; tagged profile saplings are not copied. Switches off after one square or 5 minutes; `/customtrees plant off`. Permission `customtrees.plant` (default: everyone). Settings `planting-helper.enabled`, `max-size`, `keep-active`, `timeout-seconds`.
- `/customtrees status` adds a herbarium line (collectors, players with every form, rank commands) and a planting-helper line (squares and plants planted, active helpers). All new settings have English and German labels in `/vadmin config CustomTrees`; the in-game tutorial has a page for each feature.
- Loot now uses Vystorm Core weighted loot tables (Core 0.44+, capability `loot-rolls`): tree shaking rolls `category:gathering_find`, and every species registers its shaking list as own table `customtrees:shaking/<species>` (old weights converted to rarity ranks, same odds; "nothing" stays an empty draw). New key `shaking.loot-table` (default `''` = the category; any Core table or category id overrides it). The player's luck (Luck attribute and Core loot luck) counts; `shaking.golden-apples: false` now excludes golden apples from every shaking roll, including entries an admin adds to the category. With an older Core the plugin keeps its own pick.

### Fixed

- An unreadable `herbarium.yml` whose move to `herbarium.yml.broken-<date-time>` failed would have been overwritten by the next save. A broken file now switches the herbarium to read-only until the next restart (never saved), with a clear console error explaining how to restore it.

## 1.31.0-26.2 (2026-10-29)

- New `shaking.golden-apples` (default true): set it to false and shaken oak and dark oak crowns never drop golden apples, for servers that keep them out of their economy. All `shaking` settings (on/off, rest time, max drops, minimum leaves, golden apples) now have English and German labels in `/vadmin config CustomTrees`.
- `/customtrees status` adds a line for tree shaking: switches plus how many trees were shaken, how many items and golden apples fell since the start, and how many trees are resting right now.

## 1.30.1-26.2 (2026-10-28)

- Registers itself for the Vystorm Core update check (Core 0.40.2+); older Cores are unaffected.

## 1.30.0-26.2 (2026-10-28)

- New: shake trees. Right-click a trunk with an empty hand (not sneaking) and the tree shakes: leaves rustle and a few items fall out of the crown – sticks, a sapling and the species' own fruit (apples from oak and dark oak, cocoa beans from jungle, cherry petals, sweet berries from spruce, mangrove propagules, pale hanging moss), very rarely a golden apple from oaks. Bigger crowns roll more often (one roll per 40 leaves, up to 6). Each tree then rests 5 minutes. Works for natural, custom and world trees. Permission `customtrees.shake` (default: everyone); protection plugins that cancel the click also block shaking. Settings under `shaking`.
- `/customtrees status` adds a line for world trees: enabled, height, radius, how many grew completely or partly since the start, and whether one is growing right now.

## 1.29.1-26.2 (2026-10-27)

- World-tree growth never stops because of obstacles: every planned block is placed or left out. Plants, leaves, snow, moss and soft natural ground (dirt, grass block, coarse/rooted dirt, podzol, mycelium, dirt path, sand, red sand, gravel, clay, mud, muddy mangrove roots) are replaced; roots and the trunk base also grow through water and underwater plants. Buildings, containers, tile entities, beds, signs, rails, redstone, glass, planks, bricks, crops, farmland, ice, bedrock, barriers, portals, other trees' wood, lava and crown-level water are left out.
- New `world-trees.replace-stone` (default false) also replaces natural stone (never ores); new `world-trees.max-skipped-percent` (default 100 = never refuse) replaces the fixed 30% limit. Both are in `/vadmin config CustomTrees` with de/en labels.
- Missing footprint chunks are loaded asynchronously and held by a temporary plugin chunk ticket only while the job runs (cap 400 chunks, 60 s timeout, message and nothing consumed on failure); the `world-tree.unloaded` refusal is gone.
- Too tall trees shrink to fit the build limit (Nether: roof) with proportional radius and Core minimums, and the player is told the reduced height; refused only if even height 32 does not fit. With Core 0.39.1 the underground roots are also kept above the world bottom where possible.
- Supports Core 0.39.1 roots that dig 6-14 blocks into the ground (`underground-tree-roots`); still starts on Core 0.39.0.
- New messages `world-tree.shrunk`, `too-high`, `too-large`, `load-failed`; tutorial and config texts updated.

## 1.29.0-26.2 (2026-10-27)

- World trees from the nine saplings are now Yggdrasil-scale giants from Vystorm Core 0.39.0: braided hollow trunks, arching buttress/prop roots, space-colonisation crowns with leaf curtains, vines, moss and species shapes modelled on real ancient trees. Mushrooms and Nether fungi are unchanged.
- New defaults: `world-trees.tree-height` 160 (was 128) and `tree-radius` 44 (was 28); `tree-radius` now accepts 12..48. Existing configs keep their values.
- Growth now checks that the whole footprint (about 110x110 blocks at the defaults) is loaded and fits below the build limit before planning (`world-tree.unloaded` message), grows around natural terrain, water and other trees instead of failing, still stops on buildings, and refuses plans with more than 30% left out.
- Vine faces and pale hanging moss tips are derived from the plan; block data is shared per material during validation; CoreProtect logging includes `*_WOOD` and mangrove roots.
- Require Vystorm Core 0.39.0 (`giant-world-trees`).

## 1.28.1-26.2 (2026-10-27)

- Fix: smaller mushroom and fungus squares (1x1 to 5x5) no longer block vanilla growth. Dispensers, off-hand bone meal, players without `customtrees.grow` and bone meal on soil the custom path does not accept (stone, netherrack) grow vanilla huge mushrooms and fungi again; only complete 10x10 formations stay reserved. Coal and glowstone dust on small fungi are no longer intercepted.
- Docs: plugin.yml states the Vystorm Core 0.38.0 requirement; README no longer refers to an unshipped preview page.

## 1.28.0-26.2

- Add red/brown mushrooms and crimson/warped fungi at 1x1, 2x2, 3x3 and 5x5 alongside 10x10. Largest complete squares take priority; smaller ordinary tree generation remains unchanged.
- Add per-size height/radius configuration and localized editor labels; use the same protected, bone-meal-driven staged growth path.
- Require Vystorm Core 0.38.0 (`fungus-growth-plans`).

## 1.27.0-26.2

- Add explicit 10x10 world-tree formations for nine sapling species, red/brown mushrooms and crimson/warped fungi, using Core 0.37.0 bounded plans.
- Add configurable height, crown radius and staged placement budget, localized preview/tutorial/config labels, natural-growth reservation, collision checks and player-aware protection events before bone meal consumption.
- Extend fire markers and delayed CoreProtect trunk logging to huge mushrooms and Nether fungi.

## 1.26.1-26.2 (2026-10-26)

- Reject malformed prune commands before they can fall through to sapling conversion. Reject non-finite generated-tree replacement chances during configuration validation.

# Changelog

## 1.26.0 (2026-10-25)

- Add irregular podzol/coarse-dirt surface patches around 2x2, 3x3 and 5x5 spruces, plus newly generated spruces.
- Add optional single-layer snow on empty ground around these trees. Snow defaults to cold locations; disable `settings.spruce-snow-cold-only` for decorative snow in warm biomes.
- Toggle soil and snow independently with `settings.spruce-ground` and `settings.spruce-snow`. Existing configs use the new defaults.
- Include sapling ground changes in the cancellable growth event. World-generation decoration follows the existing fresh-chunk/region restrictions. Existing snow, buildings, farmland and planted vegetation are preserved.

## 1.25.4 (2026-10-24)

- Accept the documented `open-grown` crown spelling in `/customtrees sapling` alongside `open_grown`. Empty-argument tab requests now return permission-filtered commands.

## 1.25.3 (2026-10-22)

- Build against the older Paper/Adventure API and allow servers from 1.21.8; Java 25 remains required. Use Core 0.28.1 or newer for the compatibility fixes.

## 1.25.2 (2026-10-18)
- Konfiguration im Core-Editor: ab Vystorm Core 0.27.0 ist die ganze `config.yml` unter `/vadmin config CustomTrees`
  bearbeitbar (Recht `vystorm_core.config.customtrees`); die 37 Werte des Einstellungsabschnitts tragen dort dieselben
  Beschriftungen und Grenzen. Speichern lädt wie `/customtrees reload` (geprüft; bei einem Fehler bleiben die alten
  Einstellungen aktiv und der Admin bekommt die Meldung). Ältere Cores überspringen das still.

## 1.25.1 (2026-10-18)
- Rechte: deutscher Beschreibungstext für alle Knoten und neuer Sammelknoten `customtrees.*`.
- Tab-Vorschläge: `web`, `sapling` (mit Kronenform und Größe) und `prune` werden jetzt vorgeschlagen, jeweils nur mit
  dem passenden Recht; Groß-/Kleinschreibung beim Präfix egal. Test `CommandTabTest`.

## 1.25.0 (2026-10-13)
- Tagged single saplings select a crown form and required formation size through `/customtrees sapling <form> <size>`;
  inconsistent patterns are rejected and catalyst/XP costs are refunded. This optional command requires Core 0.26.5's
  `TREE_GROWTH_PROFILES` capability; the minimum Core requirement for other features remains 0.22.0.
- Coal prices (normal, medium, giant, colossal and hedge), exact trunk/crown fire protection, and garden regrowth delay
  are editable in the Core server settings menu.
- Newly committed custom-tree trunks/crowns can receive bounded chunk-PDC fire markers. Registered tagged gardens allow
  owners to prune up to 16 leaves and regrow them after a configurable delay, with loaded-chunk, owner, permission,
  block-event and Core-region checks; existing trees are not scanned or adopted.
- Garden metadata is stored in a bounded, strict properties file and is never used to restore blocks during startup.

## 1.24.2 (2026-10-12)
- Configuration validation errors use the administrator's selected language for command, settings-menu and web reloads.
- Sneak-right-click previews the sapling pattern, estimated clearance, soil support and registered protected-region overlap without growing a tree.
- Admin status reports per-species growth totals since restart. Glowstone and coal catalyst limits can independently use a per-player cooldown and UTC-day cap; both default to disabled.

## 1.24.1 (2026-09-30)
- Tree shapes are much closer to vanilla Minecraft (with Vystorm Core 0.24.3 or newer, which builds the shapes):
  single saplings grow vanilla-like oaks (blob and fancy), birches, spruces and pines, dark and pale oaks and mangroves
  on arching roots; 2×2, 3×3 and 5×5 trees use the same leaf rules scaled up (fancy-oak clusters, mega-spruce rings,
  dark-oak roofs, pale hanging moss, hanging mangrove propagules).
- Jungle, acacia and cherry keep their earlier branching shapes, slightly extended: fuller crowns, jungle trunk and
  leaf vines with cocoa, hanging cherry blossoms, an occasional small acacia side fork with its own flat pad.
- The new-chunk pass also removes pale hanging moss and hanging mangrove propagules of the replaced vanilla tree.

## 1.24.0 (2026-09-30)
- Optional web page "Tree guide" (module `trees`) in the Vystorm web panel (browser via `/web`, in-game overlay with the
  Vystorm client mod), needs Vystorm Core 0.24.0+ with `web.enabled: true`; without it nothing changes:
  - illustrated guide with this server's configuration: sapling formations (single, 2×2, shrubs, hedge, 3×3 giant,
    5×5 colossus) as top-view diagrams with their triggers, size comparison, catalyst costs (glowstone dust + XP, coal),
    all species with silhouettes and the four architecture variants;
  - admin panel (`customtrees.admin`): the values of `/customtrees status` (live), reload button, link to the settings page.
- `/customtrees guide [species|admin]` (also `/customtrees web`) opens the guide in the overlay, else sends a login link;
  without the web platform it opens the in-game tutorial. The tutorial hint and `/customtrees status` get a guide button.
- `/customtrees` is now usable by every player (guide); `status` and `reload` still need `customtrees.admin`. Tab completion.
- Reloading (command or web) also refreshes Core's web settings page.

## 1.23.0 (2026-09-30)
- English and German language packs (`lang/en.yml`, `lang/de.yml`) via Vystorm Core's localization:
  every player sees the plugin in their Minecraft language (German clients keep the previous German texts);
  new `language` option in `config.yml` (`auto` or a fixed code); `/customtrees reload` also reloads the language files.
- English in-game guide (`tutorial_en.yml`); German players keep the existing guide.
- Server settings in the Vystorm menu are translated per viewer.
- Requires Vystorm Core 0.22.0 or newer (clear console message on older Core).
- MIT license (in the jar and the repository); English README.

## 1.22.5
- Rejects `generated-tree-scan-depth` outside 24–160 instead of clamping silently; warns about unknown worlds in `enabled-worlds`.

## 1.22.4
- Player-grown trees only replace free blocks and fire a `StructureGrowEvent` so protection plugins can filter them;
  cancelled or aborted growth refunds catalyst and XP; no synchronous chunk loads.

## 1.22.3
- Luminous-tree glowstone is decoration without drops (no glowstone duplication).

## 1.22.2
- New-chunk pass only changes fresh, untouched chunks outside protected regions; asynchronous search with a tick budget.
