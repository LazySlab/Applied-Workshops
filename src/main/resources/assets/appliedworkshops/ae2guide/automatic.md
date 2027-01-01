---
navigation:
  parent: index.md
  title: Continuous Production
  icon: minecraft:wheat
  position: 20
---

# Continuous Production

<FloatingImage src="assets/stocked.png" align="right" />

A workshop without patterns never stops producing: its machines work for as long as they have ingredients, and their products go straight to the ME network. This is great for Industrial Foregoing's hydroponic beds, Productive Bees' hives, cobblestone generators, or a row of furnaces that smelts your ores.

Their ingredients come from [Supplies](supplies.md).

If you add a pattern, the machines wait for crafting requests instead. Remove the last pattern, and they go back to continuous production.

<br clear="all" />

<a name="stop"></a>

## Stop When Stocked

By default, machines never stop. If you only want to keep a certain amount in stock, put the product in a "Stop when stocked" slot at the bottom of the "Production" tab, then enter the amount. The slot only remembers what it is and doesn't use up the item.

Once the network holds that much, the whole workshop stops: the core no longer sends ingredients or energy, nor does it take products out. The icons of the machines turn pale and show a check mark. When there is less than that amount, the workshop starts again.

Click a slot to change the amount. Enter 0 to clear it.

* **Several products**: the workshop stops when all of them are in stock. As long as one is missing, all of its machines go on.
* **One at a time**: to have products stop independently, make them in different workshops.
* **Ingredients already inside**: machines go on with them until their own energy has run out. Furnaces and the like, which don't use energy, finish all of them. Machines that don't need ingredients either, such as beehives, stop when they're full.
* **Workshops with a pattern provider**: these don't have "Stop when stocked" slots, and amounts you've set before have no effect. The slots come back when you take out the provider.
