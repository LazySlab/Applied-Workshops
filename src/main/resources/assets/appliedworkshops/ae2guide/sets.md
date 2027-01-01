---
navigation:
  parent: index.md
  title: Sets
  icon: minecraft:blast_furnace
  position: 50
---

# Sets

A set is a group of blocks that you've stored "as 1 set" with the [Workshop Selection Tool](structures.md), such as a multiblock, a hydroponic bed or a production line. The machines, pipes and hoppers inside keep running as usual. The core only puts in the ingredients and takes out the products, on the sides you choose.

<a name="sides"></a>

## Sides

When you store a set, its "Sides" tab opens. **The set doesn't start working until you mark at least one side O.**

<FloatingImage src="assets/set_sides.png" align="right" />

Click a block to select it, then click its sides to change what they're used for. A left-click starts with **O**, a right-click with **I**. All six sides of the selected block are also shown next to the model. Items, fluids, chemicals and energy are set separately.

* **O**: take out here.
* **I**: put in here.
* **I/O**: do both.
* **Empty**: don't use this side.

Shift-click to change this side of every block of the same kind, such as a row of beehives.

Drag to turn the model, right-drag to move it, and scroll to zoom. See-through blocks can't be used.

<br clear="all" />

In the picture, ore goes in at the top of the first machine, and ingots come out on the right of the last one.

Sets that don't need ingredients, such as beehives, only need an **O**. Energy is supplied by itself. To keep it away from a side, mark that side **×**.

Whatever is in a chest, a tank or a machine stays there, unless that block has a side marked **O**.

## Example: Silicon

<GameScene zoom="4" background="transparent">
  <ImportStructure src="assets/line.snbt" />
  <BoxAnnotation min="0 0 0" max="1 3 1" color="#c088f5" thickness="0.05" alwaysOnTop={true} />
  <DiamondAnnotation pos="0.5 2.5 0.5" color="#ffffff">
    Inscriber: mark the top I for the certus quartz crystals
  </DiamondAnnotation>
  <DiamondAnnotation pos="0.5 1.5 0.5" color="#ffffff">
    Hopper: moves the certus quartz dust to the furnace below
  </DiamondAnnotation>
  <DiamondAnnotation pos="0.5 0.5 0.5" color="#ffffff">
    Furnace: mark one side I for the coal, and the bottom O for the silicon
  </DiamondAnnotation>
  <IsometricCamera yaw="195" pitch="30" />
</GameScene>

In this line, the inscriber crushes certus quartz crystals, the hopper moves the dust to the furnace, and the furnace smelts it into silicon.

Mark the top of the inscriber and one side of the furnace **I**, and the bottom of the furnace **O**. There are two ways to use it:

* **Continuous production**: add certus quartz crystals and coal to the [Supplies](supplies.md), and silicon keeps flowing into your ME network.
* **On request**: encode a processing pattern with a certus quartz crystal as the input and silicon as the output. Leave out the dust in between. The coal still comes from the supplies.

AE2 cables, interfaces and buses can be part of a set, but they're no longer connected to your ME network.

<a name="only"></a>

## Different Ingredients on Different Sides

Some sets need each ingredient in a certain place. For example, to make alloys in Immersive Engineering's arc furnace, the metal and the additives have to go in through different ports. Click a side with the ingredient on your cursor, and this side only takes that ingredient and shows its icon. Click it again with the same ingredient to undo this. Once you've undone all of them, the side takes anything again.

You can name up to 9 ingredients for a side. For a fluid or chemical, use a container that holds it. You can also drag ingredients from JEI onto the sides to the left of the model.

If you don't do this, an ingredient goes into every machine that takes it. For example, both an enrichment chamber and an energized smelter take iron ore, so if both have a side marked **I**, some of the ore is smelted right away. Click the **I** side of the chamber with iron ore on your cursor, and the ore only goes into the chamber.

## Identical Sets

When you store a set that's built the same way as an earlier one, it starts out with the latest settings you've made for these, even if it faces a different direction. The same goes for a set that you've put back and store again. After that, each set has its own settings.

If a workshop has several identical sets already, you only have to set up one of them. Once you leave this tab, the others in this workshop that don't have any settings follow.

## Tanks

Some tanks have side settings in their own GUI, such as Mekanism's chemical tanks. Set one side to output before you store the set, or you can't mark it **O**.

## Altars

Altars with pedestals, such as Mystical Agriculture's infusion altar, work best with patterns. Mark one side of the altar **I/O**. Then Shift-right-click the top of a pedestal to mark it **I**, and all the other pedestals follow.

Mystical Agriculture's altars only start with a wand or a redstone signal. Before you store one, place a <ItemLink id="minecraft:redstone_block" /> below or next to the altar, and select it as well.

If you'd rather use supplies, [name the ingredient](sets.md#only) for each pedestal first, or every pedestal gets the same item.

In patterns for Ars Nouveau's enchanting apparatus, the item that goes in the middle has to come last. Don't name any ingredients on its sides.
