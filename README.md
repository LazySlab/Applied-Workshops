**English** | [简体中文](README.zh-CN.md)

# Applied Workshops

<img src="src/main/resources/logo.png" width="128" align="right" alt="">

**A room full of machines, folded into one block. Autocraft from your terminal as usual.**

The **ME Machine Room Core** does the wiring, feeding and collecting, so your machines no longer need providers, buses and pipes around every one of them.

![Before: a hall full of machines with their providers and cables. After: the same hall with one block, one ME cable and one power cable.](docs/images/cover.png)

- **Shift-click and go.** Open the core and shift-click the machines in your inventory, then a pattern provider and your patterns, and autocraft from any terminal. Need one more just like it? Click a machine, then the **+** next to "Take out". If parts are missing, autocraft them right there. Want one back? Shift-click it again.
- **Room to grow.** A new core holds 4 machines. Every spatial component you add makes room for 4, 16 or 64 more, up to 4,100, and you can have as many cores as you like.
- **One channel for each workshop.** A workshop is a group of machines that share their patterns, like a pattern provider with a machine on every side. It takes one channel, however many machines and providers are in it.
- **Find it by typing.** Search for a workshop, a machine, or anything its patterns make or use. It looks inside the machines as well, so the one hive with the diamond bees is a few letters away. `@mod` and `#tag` work as in an ME terminal.
- **Runs by itself, too.** Leave out the patterns, add an export bus and pick what to feed. The workshop keeps running on that, everything it makes goes to ME, and it stops at the amount you set. If you keep bees, put a fuzzy card in the bus, and a single slot feeds your centrifuges hundreds of kinds of comb.
- **Whole installations, in one piece.** Mark a multiblock, a hydroponic bed with its crops or a hive with its expansion box using the Workshop Selection Tool, and store all of it. Click where its products come out, and it carries on. It can go back later, block for block. A row of old machines goes in at once, too.
- **Moving house takes one block.** Your machines are not in the block itself. They stand in a room of their own in your world, and the core is what connects you to it. Break it, place it somewhere else, plug it in, carry on. Lost it? Craft a new one and pick your old room.

![The core: Shift-click A, B and C in your inventory, and they go to A, B and C above](src/main/resources/assets/appliedworkshops/ae2guide/assets/production.png)

## What to install

| | |
|---|---|
| Game | Minecraft 1.21.1 with NeoForge 21.1.234 or newer<br>Minecraft 1.20.1 with Forge 47.1.3 or newer |
| Required | Applied Energistics 2, with the GuideME it asks for: 19.2.17 or newer for 1.21.1, 15.4.0 or newer for 1.20.1 |
| Optional | **Applied Mekanistics** for chemicals<br>**Applied Flux** to run machines on the FE in your ME storage<br>**Industrial Foregoing Souls**, **Time in a Bottle** or **Just Dire Things** to [speed machines up](#speeding-machines-up)<br>**FTB Teams** to recover your teammates' rooms as well as your own |

Install it on the server and on every client.

> **This is an early version.** Try it in a new world first, and back up the whole world before it goes into one you care about. The machines are kept in the world, not in the core item, so take them out before you remove the mod.
>
> Their room is a dimension of its own, so Minecraft shows its notice about experimental settings once per world, as it does for any mod that adds one. Going on is fine.

## Three steps

1. **Place the core.** Craft it from one ME Pattern Provider and one empty 2³ Spatial Storage Cell, in any arrangement. Connect it to your ME network, and to an FE cable if your machines need power. AE2's own machines can do without: they run on your ME network. Everything works as long as the chunk with the core in it is loaded.
2. **Store a machine.** Right-click the core: one empty workshop is waiting inside. Shift-click a machine in your inventory (A in the picture) and it moves in. If it needs upgrades or settings first, set it up on top of the core, then click the down arrow at the end of the machine row.
3. **Add patterns.** Shift-click a pattern provider in your inventory (B) for nine slots, then your encoded processing patterns (C).

That's it. Go craft something from your terminal. A good first one is sand to gravel in a Mekanism Enrichment Chamber: it needs no settings at all.

Everything else is explained in the game. Press the **?** beside the core's screen to open the *Applied Workshops* chapter of the AE2 guide. Holding **G** over the core item works too, unless your modpack has unbound that key, as ATM10 has. You can also read it here: [the core](src/main/resources/assets/appliedworkshops/ae2guide/core.md), [the selection tool](src/main/resources/assets/appliedworkshops/ae2guide/structures.md), [sides](src/main/resources/assets/appliedworkshops/ae2guide/sides.md), [power](src/main/resources/assets/appliedworkshops/ae2guide/power.md), [status and troubleshooting](src/main/resources/assets/appliedworkshops/ae2guide/questions.md).

## Multiblocks

Craft a **Workshop Selection Tool** from three certus quartz crystals, a fluix crystal and an iron ingot. Draw a box around the multiblock, up to 18 blocks each way, and store it in one piece. A set takes one bay for every 27 blocks (3×3×3), or one for every machine in it if that is more.

It turns up as a model on the "Sides" tab. Click the side its products come out of, and the side for ingredients if it needs any, and it starts. The next one just like it is set up already.

## Speeding machines up

All of these are optional, work as they do out in the world, and add up:

- **Soul Surges** (Industrial Foregoing Souls): up to six for each machine. They burn souls from a soul pipe that touches the core. On 1.21.1, with Soulplied Energistics, they can use the souls in your ME storage, too.
- **Time in a Bottle**: click a machine in the core with it.
- **Time Wand** (Just Dire Things, 1.21.1 only): click a machine with it, or give the machine an **Advanced Clicker** and put the wand into that, and it keeps going by itself. The FE comes from the core, and the Time Fluid from your ME storage. A pack can turn this off for clickers, as ATM10 does.

In a set you choose which block gets them.

## Which machines work

Most single-block machines can be stored. Whether one can also be used for autocrafting depends on what it offers to automation. We have autocrafted with all of these on 1.21.1:

| Mod | Machines |
|---|---|
| AE2, ExtendedAE, Advanced AE | Inscriber, Extended Inscriber, Reaction Chamber |
| Mekanism (chemicals need Applied Mekanistics) | Enrichment Chamber, Chemical Infuser, basic injecting, purifying, crushing and smelting factories, enriching factories of all four tiers |
| Industrial Foregoing | Dissolution Chamber, Resourceful Furnace, Latex Processing Unit |
| Ender IO | SAG Mill |
| Iron Furnaces | Iron Furnace |
| Mystical Agriculture | furnaces, Seed Reprocessor |
| Productive Bees | Powered Centrifuge |
| Actually Additions | Crusher, Powered Furnace |
| Hostile Neural Networks | Loot Fabricator |
| Integrated Dynamics | Mechanical Squeezer, Mechanical Drying Basin |
| Oritech | Pulverizer |

- Multiblocks go in as a set, with the selection tool. These were stored in one piece, kept running inside, and went back the way they were: Mekanism's SPS, Immersive Engineering's crusher, Modern Industrialization's steam blast furnace, Industrial Foregoing's hydroponic beds with their crops, Productive Bees' hives with expansion box and feeding slab, the modular hive and centrifuge from Modular Bees, XyCraft's extractor together with the water and lava beside it, and Powah's energizing orb with its rods.
- We have autocrafted with these as a set: Immersive Engineering's arc furnace, refinery and mixer, Modern Industrialization's electric blast furnace, implosion compressor and heat exchanger, Mekanism's fusion reactor, Mystical Agriculture's altars, Actually Additions' empowerer, Ars Nouveau's enchanting apparatus and the foundry from Productive Metalworks.
- Modern Industrialization needs one of its own settings switched on before the core can power it, see [power](src/main/resources/assets/appliedworkshops/ae2guide/power.md).
- The core only delivers FE. Machines that need rotation (Create) or air pressure (PneumaticCraft) can be stored, but won't run.
- Bedrock and the like stay where they are. A Mekanism machine that is set to private can only be moved by its owner. The pipes of some mods do not come along with an installation: Pipez, LaserIO, XNet, Refined Storage and Integrated Dynamics.

## Good to know

- Anyone can open a core, same as AE2's own blocks. If you'd rather they didn't, claim your base. Everyone on the same ME network can autocraft with it and swap patterns in the pattern access terminal.
- The core takes processing patterns. Crafting patterns still belong next to a Molecular Assembler.
- Advanced AE's Advanced Processing Patterns work too, and go in on the sides they name. They need a row of their own: add the 9-slot Advanced Pattern Provider first.
- In our test, 1,024 furnaces smelting inside one core took 0.85 ms out of the 50 ms that a server tick has.

## Server settings

`appliedworkshops-server.toml`:

| Setting | Default | What it does |
|---|---|---|
| `channelMode` | `1` | How channels are counted. `0`: one for the whole core; `1`: one for each workshop; `2`: one for each provider and each export bus |
| `slots2`, `slots16`, `slots128` | `4`, `16`, `64` | How many bays a 2³, 16³ or 128³ spatial component adds. Every core comes with one 2³ |
| `extraComponents` | `64` | How many more spatial components one core can hold |

## For developers

The branch `main` is for Minecraft 1.21.1, the branch `1.20.1` for 1.20.1.

```bash
tools/gradle.sh build      # the jar ends up in build/libs/
tools/verify.sh            # all tests, 15 to 25 minutes
tools/guide.sh             # takes pictures of every guide page in a real client, in both languages
tools/guide.sh pictures    # retakes the pictures of the screens used in the guide
```

The mods needed to compile and test are listed in [build.gradle](build.gradle). They are read from `local-mods/`, or from the folders in `AW_MODS` and `AW_EXTRA_MODS`. The full run also needs Python 3, Xvfb and Mesa's software renderer.

## License

[MIT](LICENSE). AE2 and the other mods mentioned here are not included, and have licenses of their own.
