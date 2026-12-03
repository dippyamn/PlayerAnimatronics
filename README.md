# PlayerAnimatronics (Paper plugin)

Player-recorded Animatronics for theme-park Minecraft servers/maps. Pure Paper AP (no Fabric, no NMS, no packet library, no plugin dependents)

Record yourself, then watch a mannequin animatronic act it out: walking, looking around, sneaking,
punching/swinging, and the items you hold or wear. Fully usable from **command blocks** and the console.

(Formerly "Performer". Recordings in `plugins/Performer/recordings/` are copied over automatically on first start.)

## Build
    gradle build          # jar -> build/libs/PlayerAnimatronics-1.2.0.jar
(needs JDK 25; if `26.3.build.+` doesn't resolve, pin the exact paper-api build in build.gradle.kts)

## Commands
`/playeranimatronics`, aliases `/animatronic`, `/pa`, `/performer`. Permission `playeranimatronics.use` (op by default;
command blocks and console always work).

| Command | What it does |
|---|---|
| `/pa record <name> [player] [overwrite]` | 3-second countdown, then everything the player does is recorded |
| `/pa stop [player]` / `/pa cancel [player]` | stop and save / discard |
| `/pa play <name> [placement] [yaw <deg>] [speed] [loop] [tag <tag>]` | perform a recording |
| `/pa skin <recording> <player\|reset>` | change which skin the animatronic wears (saved into the recording, any time after recording) |
| `/pa name <recording> <text\|hide\|reset>` | give it a floating name (`&` color codes, spaces ok), or `hide` the nametag (saved) |
| `/pa size <recording> <scale\|reset>` | tiny or giant animatronic: `0.5` = half size, `2` = double (0.0625 - 16) (saved) |
| `/pa stopplay [id\|tag\|all]` | stop performances |
| `/pa playing [tag]` | list performances; with a tag it succeeds only if that one is running |
| `/pa list`, `/pa delete <name>` | manage recordings |

`[player]` can be a name or a selector (`@p`, `@a[distance=..5,limit=1]`, ...). Without it, the sender is used (players only).

### Placement for `play`
- *(none)* – at the place it was recorded
- `here` – 3 blocks in front of you, facing you. From a **command block**: on top of the block, as recorded.
- `here <player|@selector>` – 3 blocks in front of that player, facing them
- `at <x> <y> <z>` – exact spot; `~` relative coords work from players and command blocks
- `yaw <deg>` – with `at`/default placement, rotate so the performer starts out facing that direction

Per-performance overrides (don't change the saved recording): `skin <player>`, `name <text_with_underscores|hide>`
and `size <scale>`, e.g. `/pa play intro at ~ ~ ~3 skin Notch name &6Guide_Bot size 1.5`.

### Block interactions
While recording, these are captured: **placing and breaking blocks, and using doors, trapdoors, fence gates, levers and buttons**.
(`/pa stop` tells you how many were captured.) Replay is opt-in because it changes the world:
- `blocks` – replay them in sync with the animatronic (placed blocks appear with sound, broken ones vanish with particles - no drops)
- `restore` – put everything back when the performance ends. With `loop`, blocks are always reset at the start of each loop.
- Replay moves with the performance (`at <x> <y> <z>` shifts the blocks too), but it needs the **recorded orientation**,
  so `blocks` can't be combined with `here <player>` or `yaw`. Not captured: chests/containers, redstone dust, pistons, signs, fluids.
- Interactions go through physics, so a replayed lever or button still powers redstone/lamps.

### Smoothing
Positions are cubic-interpolated and head/body turns are eased (`position-smoothing`, `rotation-smoothing` in config.yml).
Set `rotation-smoothing: 1.0` for exact, unsmoothed rotation.

Other options: `speed` (e.g. `0.5`, `2`), `loop`, and `tag <tag>` to name the performance.

## Command block tips
- Every subcommand returns success/failure, so **comparators and conditional command blocks** work
  (e.g. `play` fails if the recording is missing, the world isn't loaded, or too many performances are running).
- **Tagged performances** can be controlled without knowing numeric ids:
  `/pa play intro here @p tag stage1`, then `/pa stopplay stage1`, or `/pa playing stage1` as a "still running?" check.
- A tag that is already running isn't started twice, so a repeating/always-active block won't stack copies.
- Examples:
  - Pressure plate triggers show: `/pa play intro at ~ ~1 ~3 yaw 180 tag intro`
  - Perform for the nearest player: `/pa play welcome here @p tag welcome`
  - Record from a block: `/pa record take1 @p` ... `/pa stop @p`

## What's recorded (every tick)
Position, head direction, body direction, sneaking / swimming / elytra pose, arm swings (punching, mining, hitting),
main-hand and off-hand items, armor. The mannequin wears your skin.

## Not recorded
Chat, eating/bow animations, jumps beyond the position change, sounds.

Note: skin/name/size/block events are stored in the recording (file format v3). Older files load fine; newer files won't open in older builds.
Skins of players who are offline are fetched from Mojang, so the server needs internet access for that.
