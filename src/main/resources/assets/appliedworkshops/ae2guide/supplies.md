---
navigation:
  parent: index.md
  title: Supplies
  icon: ae2:export_bus
  position: 30
---

# Supplies

Supplies keep the machines in a workshop filled with the items, fluids or chemicals you choose, without any crafting request. It's as if every machine had an <ItemLink id="ae2:export_bus" /> attached. Use them for ingredients, water, fuel and catalysts.

## Installation

Open the "Supplies" tab and click "Add" to [install](core.md#parts) an <ItemLink id="ae2:export_bus" />. Each workshop can have one. It provides 9 slots and doesn't need any acceleration cards.

## Settings

<FloatingImage src="assets/supplies.png" align="right" />

Click a slot to select it and change its settings.

**Slot**: click it with an item on your cursor, or drag one in from JEI. The slot only remembers what it is and doesn't use up the item. Right-click with a bucket or tank to supply the fluid or chemical inside it instead.

**Side**: which side of the machine this goes into. "Auto" prefers the top for ingredients and the four sides around it for fuel. If the machine doesn't accept that, it tries the others. You'll rarely have to change this.

**Fill**: each machine gets as much as it can hold. Click this button to keep a fixed amount in each machine instead.

**Autocraft**: requests more when the network runs out. This button only shows up once there is a crafting card. Click it to turn autocrafting off for the selected slot.

<br clear="all" />

[Sets](sets.md#sides) don't have a "Side" setting here. They take everything in on the sides marked **I**.

## Upgrades

Next to the icon of the export bus are two slots for one card each. Click an empty one to add its card. The cards only affect this workshop. When you remove the bus, you get them back as well.

* <ItemLink id="ae2:crafting_card" />: requests more of a supply when the network runs out.
* <ItemLink id="ae2:fuzzy_card" />: supplies [every variant](supplies.md#fuzzy) of an item, regardless of damage, enchantments and other data.

## Status

The text next to the card slots shows whether everything works. A slot with a problem has an orange frame. Hover over it to see why.

| Status | Meaning |
|---|---|
| Online | Everything works |
| Missing | There isn't enough of this in the network |
| Doesn't fit | No machine accepts this, or not from the selected side |
| Offline | The workshop isn't connected to a network. See [Status and Troubleshooting](questions.md) |

## Several Ingredients

The button next to the card slots changes the scheduling mode, just like on a regular export bus. It doesn't need a capacity card.

* **Default**: slots are served in order, and machines are always kept full. The next ingredient follows when the network has run out of the first. For example, a row of furnaces supplied with raw iron and raw gold smelts all of the iron first, then the gold.
* **Round robin**: when a machine has used up its ingredients, it gets the next kind. In a row of furnaces, some will smelt the iron and others the gold.
* **Random**: when a machine has used up its ingredients, it gets a random kind.

With round robin and random, a machine gets one stack at a time. To make it change more often, click "Fill" and enter a smaller amount. If the machine uses several at a time, enter a multiple of that, or what is left over will block its slot. Fluids, chemicals and fuel are always kept full. For a minute after you've added something new, machines only get four at a time.

In machines with several input slots, each ingredient gets one slot first, then the rest are filled. So an alloy smelter gets both copper and tin.

<a name="fuzzy"></a>
## Fuzzy Matching

With a <ItemLink id="ae2:fuzzy_card" />, a slot stands for every variant of the same item. For example, put in an iron sword, and the machines get all iron swords in the network, no matter how worn they are or how they are enchanted. Machines work through one variant after another and skip those they don't accept.

* A variant that also has a slot of its own follows the settings of that slot.
* With a crafting card as well, only the variant shown in the slot is crafted, and only after the network has run out of all of them.
* In Productive Bees, the combs of all bees are the same item, so a single slot is enough for them. Comb blocks need another one. Milky, powdery, ghostly and vanilla combs are separate items.

## Workshops With Patterns

Workshops with patterns can have supplies, too. Use them for fuel, grinding balls, catalysts and gases, and leave these out of the patterns.

Don't supply the main ingredients of your patterns, though. The machines would always be busy with them, and there'd be no room for what a crafting request needs. If you want machines to run all the time, put them in another workshop without patterns.
