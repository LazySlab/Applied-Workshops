---
navigation:
  parent: index.md
  title: Status and Troubleshooting
  icon: minecraft:writable_book
  position: 110
---

# Status and Troubleshooting

The core's GUI uses colors to show how your workshops and machines are doing. Hover over a workshop or a machine for the details.

![The status of workshops and machines](assets/states.png)

The bar on the left of a workshop:

A. **Orange**: something is wrong. Hover over it to see what, then look that up under "Messages" below. If the list is too long to show at once, its scroll bar marks the workshops that have stopped in orange, too.

B. **Green, full height**: working at full capacity. More machines would speed it up.

C. **Green, half height**: working.

D. **No bar**: idle.

The icon of a machine:

E. **Green frame**: working.

F. **Orange frame**: its ingredients don't go in, it has ingredients but isn't working, or it has no output side yet.

G. **Pale, with a check mark**: there's enough of the products, so the workshop has stopped. See ["Stop when stocked"](automatic.md#stop).

H. **Red energy bar**: if the whole bar is red, the machine has run out of energy.

I. **Blue corners**: this is a [set](sets.md).

## Messages

**No power**: the machine has run out of energy. Connect an energy cable to the core. See [Power](power.md).

**No output side set yet**: a [set](sets.md#sides) needs at least one side marked **O** before it starts working. Click its icon to choose one.

**Waiting to insert**: an ingredient is waiting to go into the machine, but nothing has gone in or come out for a minute. If the machine is working, just wait until it's done. If not, check the machine's [sides](sides.md), and whether the pattern is in the right workshop.

**Loaded, but nothing happens**: the machine has ingredients but hasn't done anything for a minute. Check whether it's missing fuel, energy or a part, and whether the pattern is in the right workshop. In a set, an ingredient may also have gone in on the wrong side. Correct the sides, put the set back, and take the ingredient out in the machine's own GUI. When you store the set again, it keeps its settings.

**… is done, but can't get out**: a crafting job is waiting for a product inside the machine, but none of the sides marked **O** leads to it. For example, products only come out of the bottom of a furnace. Mark another side **O**.

**Not enough …**: the network has run out of one of your [supplies](supplies.md), or there's too little left for the machine to start.

**ME is full**: the network has no storage space left, so products stay in the machine. It carries on once you add more storage.

**Offline**: the core isn't connected to a network, or the network has no energy.

**No channel**: each workshop needs 1 [channel](ae2:ae2-mechanics/channels.md). Connect the core with a [dense cable](ae2:items-blocks-machines/cables.md), or drag your most important workshops to the top of the list so that they get channels first.

If you set `channelMode` to `0` in the server config, `appliedworkshops-server.toml`, the whole core only uses 1 channel.

## A Crafting Job Is Stuck, but Where?

Type the item that it's waiting for into the [search box](core.md#search) at the top right of the core. That opens the workshop with the pattern for it.

If the pattern is in the wrong workshop, move it to the right one. Then click "Take out" and remove the wrong ingredients from the machine.

## A Set Is Working, but Nothing Arrives

Open its ["Sides"](sets.md#sides) tab and check whether the block that makes the products has a side marked **O**. If a hopper or pipe moves them into a chest, mark that chest instead. Items, fluids and chemicals are set separately.

If a tank can't be marked **O**, [place the set back in the world](structures.md), open the tank and switch one of its sides to output. Then store the set again.
