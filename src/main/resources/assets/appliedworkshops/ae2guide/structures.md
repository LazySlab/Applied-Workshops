---
navigation:
  parent: index.md
  title: Workshop Selection Tool
  icon: selection_tool
  position: 40
item_ids:
  - selection_tool
---

# The Workshop Selection Tool

<ItemImage id="selection_tool" scale="4" />

The Workshop Selection Tool stores a whole area of the world in an <ItemLink id="core" />. Use it to move a multiblock or a production line in one piece, or to store many single machines at once.

## Selecting

* Right-click a block to extend the selection to it. Click two opposite corners of a build to select all of it. If there are no blocks in its corners, click the outermost ones.
* Clicking a finished multiblock or a crafting CPU usually selects the whole thing.
* Sneak and right-click to undo the last click. Keep holding to clear the whole selection.

You can click blocks up to 64 blocks away. A selection can be up to 18 blocks long on each side.

Machines that can be stored on their own are marked pink. Blocks that can't be moved are marked red, and the reason is shown below your crosshair.

## Storing

When you're done, right-click the core with the tool in your main hand, then click one of the two buttons. Each tool has its own selection. The core can be in a different dimension.

![Store the selection as 1 set, or as 3 machines](assets/choose.png)

<Row gap="20">
  <Column>
    As 1 set
    <GameScene zoom="3" background="transparent">
      <ImportStructure src="assets/multiblock.snbt" />
      <BoxAnnotation min="0 0 0" max="3 3 3" color="#c088f5" thickness="0.06" alwaysOnTop={true}>
        All 27 blocks are stored together and take up 1 bay
      </BoxAnnotation>
      <IsometricCamera yaw="195" pitch="30" />
    </GameScene>
  </Column>
  <Column>
    As 3 machines
    <GameScene zoom="3" background="transparent">
      <ImportStructure src="assets/row.snbt" />
      <BlockAnnotation x="0" y="1" z="0" color="#ff8ced">
        Stored, takes up 1 bay
      </BlockAnnotation>
      <BlockAnnotation x="1" y="1" z="0" color="#ff8ced">
        Stored, takes up 1 bay
      </BlockAnnotation>
      <BlockAnnotation x="2" y="1" z="0" color="#ff8ced">
        Stored, takes up 1 bay
      </BlockAnnotation>
      <IsometricCamera yaw="195" pitch="30" />
    </GameScene>
  </Column>
</Row>

**As 1 set** stores every block in the selection and keeps them in place relative to each other. Use it for multiblocks, hydroponic beds with their crops, beehives with expansion boxes, and production lines with their own pipes. It won't start working until you've chosen its [sides](sets.md#sides).

**As 3 machines** only stores the machines. Hoppers, chests and everything else stay where they are. Use it for a row of machines that aren't connected to each other.

The button shows how many [bays](bays.md) the set takes up. Single machines take up 1 bay each.

If the current workshop has no machine of the same kind, the core switches to an empty workshop when you open it. To use a different one, click it in the list on the left before you click the button.

## Placing a Set Back

The icon of a set has blue corners. Select it, then choose how to place it back in the world:

* **Put back** returns it to where it came from. You don't have to be nearby. The space has to be empty, but grass, snow, flowers and water don't matter.
* **Move…** needs the selection tool in your inventory. You'll see an outline of the set in the world. Right-click to place it, or sneak and right-click to cancel. Sets can't be rotated.

## Blocks That Can't Be Moved

If even one block in the selection can't be moved, the selection can't be stored as a set. The most common ones are:

* Unbreakable blocks such as bedrock, and blocks that aren't meant to be moved, such as spawners and budding amethyst.
* Other players' machines, and blocks in protected claims.
* Water and lava that would flow out of the selection, and flowers and crops growing on a block outside of it. Include the blocks next to them.
* Multiblocks that are only partly selected, and drawer controllers connected to drawers outside the selection.
* Pipes and cables from Pipez, LaserIO, XNet and Refined Storage, and Create's belts. Hoppers and the pipes of Mekanism, Ender IO and Modern Industrialization are fine.
* Productive Bees' hives without a simulator upgrade, because their bees would fly away.
* Mobs and item frames.

Items on the ground stay where they are.

## Recipe

<RecipeFor id="selection_tool" />
