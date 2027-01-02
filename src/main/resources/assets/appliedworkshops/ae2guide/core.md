---
navigation:
  parent: index.md
  title: ME Machine Room Core
  icon: core
  position: 10
item_ids:
  - core
---

# The ME Machine Room Core

<BlockImage id="core" scale="5" />

The ME Machine Room Core holds machines and lets them work for your ME network. If this is your first one, start with the [three steps](index.md).

Each core has a room of its own in a separate dimension. That's where its machines are moved to, and they keep running there as long as the core's chunk is loaded. They use the same ingredients, the same energy and the same amount of time as they would in the world.

## The GUI

<FloatingImage src="assets/core.png" align="right" />

A. **Workshops**: click one to open it, or drag it to change the order. The bar on its left shows its [status](questions.md). With the buttons below, you can add, rename and delete workshops. You can only delete one without machines.

B. **[Search](core.md#search)** finds the workshops with something of that name in them.

C. **Tabs**: "Production" is for machines and patterns. The other two are [Sides](sides.md) and [Supplies](supplies.md).

D. **Machines** in this workshop. Hover over one to see what's inside, or click it to select it. See [Adding and Removing Machines](machines.md).

E. **Store**: takes the machine standing on the core and puts it in this workshop.

F. **Pattern providers** give the workshop one row of 9 pattern slots each. Click "+" and "-" to add or remove one. The numbers show how many rows are online.

G. **Patterns** are shown as their product. A green bar on the right means that this row is online.

H. **Sidebar**: a slot for an [induction card](power.md), and buttons for [machine bays](bays.md), [room recovery](core.md#recovery) and this guide.

<br clear="all" />

<a name="workshops"></a>
## Workshops

A workshop is a group of machines that share their patterns. It works like a pattern provider with a machine on every side: when you request something, the ingredients go to one machine after the other, and machines without enough room are skipped.

It's best to give each kind of machine a workshop of its own. If two kinds accept the same ingredient, it could end up in the wrong one. To move a machine to another workshop, drag its icon onto that workshop in the list.

If several workshops have the same pattern, they all work on it at once, just like several pattern providers would.

By default, each workshop uses 1 [channel](ae2:ae2-mechanics/channels.md), no matter how many machines and providers it has. If there aren't enough channels, the workshops at the top of the list get theirs first.

<a name="search"></a>
## Searching

<FloatingImage src="assets/search.png" align="right" />

When you type into the search box, only the workshops where it was found stay on the list, and the first one opens by itself. Workshops with that name come first, then those that have such a machine, make it or use it, and last those with it inside a machine. The icons on the right of a workshop show where it was found. Once it's open, all other slots fade.

While you search, there are four icons to the left of the box. Click one to search only there, or Shift-click to pick several:

* **Machine**: the names of workshops and machines.
* **O**: what patterns make, and the items under "Stop when stocked".
* **I**: what patterns use, and the items in the [Supplies](supplies.md).
* **Chest**: what's inside the machines, such as bees, seeds, upgrades and presses.

It works like the search in an ME terminal: `@` searches for mods, `#` for tags, `$` for tooltips and `*` for IDs. Drag an item from JEI onto the search box, or click the box while holding an item, to fill in its name. Right-click to clear it.

<br clear="all" />

## Patterns

Shift-click a <ItemLink id="ae2:processing_pattern" /> in your inventory to put it in the current workshop. Workshops also show up by name in the <ItemLink id="ae2:pattern_access_terminal" />.

The core doesn't take crafting patterns. Those still belong in a pattern provider next to a <ItemLink id="ae2:molecular_assembler" />.

With Advanced AE installed, the core also takes **Advanced Processing Patterns**. They say which side of the machine each ingredient goes in on, see [Sides From a Pattern](sides.md#advanced). Add an **Advanced Pattern Provider** first. Each one gives you a purple row of pattern slots, and these patterns only fit in there. The extended provider with 36 slots can't be used.

**Blocking** works like the blocking mode of a pattern provider: machines that still hold ingredients of a pattern don't get any more. It's off by default.

<a name="parts"></a>
## Adding Parts

When you click "+", "Add" or an empty card slot, the part is taken from your inventory first, then from the ME network.

If there is none in either, but the network can craft it, AE2's crafting plan opens. Click "Start", and you're back in the core. Click once more when it's done to add the part.

<a name="recovery"></a>
## Moving and Recovering a Core

When you break a core, its machines don't drop. They stay in their room. Place the core somewhere else, connect it to a network, and they'll carry on.

If you lose a core, place a new one and leave it empty. Click <ItemImage id="core" scale="0.8" /> "Recover a room" in the sidebar, then choose the old room. The list shows the machines in each room and where its core used to be. The old core stops working.

To delete a room you no longer need, click the red "×" on its right. The machines in it are lost for good.

## Multiplayer

Like AE2's own blocks, a core can be opened by anyone. To keep other players from using or breaking it, protect the area with a mod like FTB Chunks.

Only the player who placed a core can recover or delete its room. With FTB Teams, everyone in their team can recover it, too.

Players on the same network can request crafting and swap patterns through an <ItemLink id="ae2:pattern_access_terminal" /> without opening the core.

## Recipe

<RecipeFor id="core" />
