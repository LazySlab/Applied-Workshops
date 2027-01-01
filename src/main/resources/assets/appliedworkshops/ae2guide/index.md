---
navigation:
  title: Applied Workshops
  icon: core
  position: 90
---

# Applied Workshops

<GameScene zoom="4" background="transparent">
  <ImportStructure src="assets/network.snbt" />
  <BlockAnnotation x="3" y="0" z="0" color="#b488ff">
    The ME Machine Room Core, connected to the ME network. If your machines need FE, connect an energy cable to any side
  </BlockAnnotation>
  <DiamondAnnotation pos="3.5 1.5 0.5" color="#ffffff">
    A machine placed here can be stored in the core
  </DiamondAnnotation>
  <IsometricCamera yaw="195" pitch="30" />
</GameScene>

The <ItemLink id="core" /> holds many machines in a single block. They work as usual, but no longer need any cables or pipes: the core delivers their ingredients, powers them, and sends their products to the ME network.

## Three Steps

<FloatingImage src="assets/production.png" align="right" />

1. Place the core and connect it to your ME network. If your machines need FE, connect an energy cable to any side of the core as well.
2. Right-click the core. In your inventory, Shift-click a machine (A), an <ItemLink id="ae2:pattern_provider" /> (B) and an encoded <ItemLink id="ae2:processing_pattern" /> (C). Each goes to the place with the same letter in the picture.
3. Request something at any terminal.

## What's Next

* To take a machine out, Shift-click it again.
* To add a different kind of machine, click "New" first. That gives it a [workshop](core.md#workshops) of its own.
* A new core has room for 4 machines. See [Machine Bays](bays.md) to add more.
* To let machines run all the time, without requesting anything, see [Continuous Production](automatic.md).
* For beehives, multiblocks and whole production lines, see [Workshop Selection Tool](structures.md).
* If a machine doesn't work, see [Status and Common Questions](questions.md).

<br clear="all" />

## Contents

<SubPages icons={true} />
