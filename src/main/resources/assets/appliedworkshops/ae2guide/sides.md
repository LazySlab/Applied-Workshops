---
navigation:
  parent: index.md
  title: Sides
  icon: ae2:certus_quartz_wrench
  position: 60
---

# Sides

On the "Sides" tab, you choose which sides of a machine the core uses for ingredients, products and energy. Most machines work without any changes.

This page is about single machines. Sets work differently, see [Sets](sets.md#sides).

## Settings

<FloatingImage src="assets/sides.png" align="right" />

Click a side to change what it's used for. Items, fluids, chemicals and energy are set separately.

* **I**: put in here.
* **O**: take out here.
* **I/O**: do both.
* **Empty**: don't use this side.

All machines in a workshop share these settings. Left and right are as you see them when you look at the front of the machine.

<br clear="all" />

By default, ingredients go in at the top, products come out on the right and at the bottom, and energy goes in on all sides.

If a machine can't use these sides, the core picks others by itself and marks them with colored corners. A crossed-out letter means that the machine can't use that side.

## A Machine's Own Settings

Some machines, such as Mekanism's, have side settings in their own GUI. New machines are ready to use. If you've changed those settings, the core only uses the sides that the machine has open.

[Supplies](supplies.md) don't use the settings on this tab. They have a "Side" setting of their own.

<a name="advanced"></a>
## Sides From a Pattern

Advanced Processing Patterns from Advanced AE say which side an ingredient goes in on. The core tries that side first. It's north, south, east, west, up or down in the world, no matter which way the machine faces. If the machine doesn't accept the ingredient there, or the pattern doesn't name a side, the settings on this tab are used.

A set only uses the sides that are marked **I**.

## When to Change a Side

* **Ingredients never go in**, and the GUI shows "Waiting to insert": find out which side the machine accepts this item from, and set that side to **I**.
* **Products stay in the machine**: find out which side the machine outputs from, and set that side to **O**.
* **Different slots need different sides**, as with the inscriber: see [Example: Processor Automation](inscriber.md).
