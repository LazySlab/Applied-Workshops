---
navigation:
  parent: index.md
  title: Power
  icon: minecraft:lightning_rod
  position: 70
---

# Power

Most machines use FE. Connect an energy cable to any side of the core, and the core powers all of its machines. If there isn't enough, it's shared evenly among them.

Machines from AE2 and its add-ons, such as the <ItemLink id="ae2:inscriber" />, can run on the ME network's own energy and don't need any FE. If the core has FE, they use that first. Machines from other mods never use the ME network's energy.

## The Energy Bar

The bar below a machine's icon shows how much energy it holds. If the whole bar is red, the machine has run out. Hover over a machine to see how much it uses per tick.

If the bar never fills up while the machine is working, there isn't enough energy, and the machine slows down. Use a faster cable, or connect another one to a different side of the core.

## Induction Card

With Applied Flux installed, you can put an induction card in the core's sidebar. If your cables can't keep up, the core uses the FE stored in the ME network.

## Other Kinds of Energy

The core can't supply other kinds of energy, such as Create's rotation or PneumaticCraft's pressure. Machines that need them don't work when you store them on their own.

Day, night and weather in the machine rooms are the same as in the Overworld: machines that need sunlight work during the day, and bees stay in at night and when it rains.

## Modern Industrialization

Modern Industrialization's machines run on EU, and only accept FE once the conversion is turned on. Some modpacks have already done that: store one of these machines, and if there's an energy bar below its icon, it's ready to use.

If there isn't, you can set `bidirectionalEnergyCompat` to `true` in `config/modern_industrialization-startup.toml`, then restart the game. On a server, this is up to its admin. EU and FE can then be converted both ways, which affects the balance of a modpack. That's why it's off by default.
