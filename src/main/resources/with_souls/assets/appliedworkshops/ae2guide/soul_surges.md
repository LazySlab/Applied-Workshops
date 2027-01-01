---
navigation:
  parent: index.md
  title: Soul Surges
  icon: industrialforegoingsouls:soul_surge
  position: 90
---

# Soul Surges

Soul Surges from Industrial Foregoing Souls also speed up machines inside a core. Each machine can have up to 6 of them. The speed and the souls they burn are the same as with Soul Surges on all six sides of the machine.

## Installation

<FloatingImage src="assets/surges.png" align="right" />

Click a machine to select it. A slot for Soul Surges appears to the right of its name.

* Pick up some Soul Surges and click the slot: left-click inserts the whole stack, right-click inserts one. Click with an empty cursor to take them out.
* If the slot is empty, click it with an empty cursor to [add](core.md#parts) Soul Surges: left-click fills it up, right-click adds one.
* Shift-click Soul Surges in your inventory to share them evenly among the machines in the current workshop. Machines in a set don't get any this way, see below.

The number in the corner of a machine's icon shows how many it has. Hover over the machine to see its speed and how many souls it burns per minute.

When you take a machine out, its Soul Surges return to your inventory. If you add another machine with "+", it doesn't get any.

<br clear="all" />

## Souls

Connect a Soul Pipe to the core to supply it with souls. If Soulplied Energistics is installed, the core can also use the souls in your ME network, but it uses those from the pipe first.

Soul Surges burn souls all the time, even when the machine is idle. If there aren't enough, the number on the icon turns red, and the machine slows down.

## Sets

Every machine in a [set](sets.md) can have up to 6 Soul Surges of its own.

Pick up some Soul Surges from your inventory and click the set on the "Production" tab to open its "Sides" tab. Every block that can be sped up is outlined in the model. Click one to install them.

![Only the smelter at the back has 6 Soul Surges](assets/set_surges.png)

Just like in the world, only the block of a multiblock that does the work can be sped up. That's usually the controller.

## Time in a Bottle and Time Wands

They work on machines inside a core as well, by hand or with an Advanced Clicker, and add to the Soul Surges: a machine with 6 of them and a Time Wand at 128× runs 153 times as fast. See [Adding and Removing Machines](machines.md).

## If a Machine Doesn't Get Faster

* **It's waiting for ingredients**: a crafting CPU can only send out a few patterns per tick. Multiply both the inputs and the outputs of the pattern by 64, or add <ItemLink id="ae2:crafting_accelerator" />s to the CPU.
* **It's short of energy**: a machine that runs 25 times as fast also uses 25 times as much energy. If its energy bar doesn't fill up, see [Power](power.md).
* **It can't be sped up**: some mods don't allow it. The same goes for AE2's own machines, such as the inscriber, because the ME network controls their speed.
