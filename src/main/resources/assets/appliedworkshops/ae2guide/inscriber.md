---
navigation:
  parent: index.md
  title: "Example: Processor Automation"
  icon: ae2:logic_processor
  position: 100
---

# Example: Processor Automation

AE2's own [processor automation](ae2:example-setups/processor-automation.md) needs five inscribers and several subnets. Inside a core, a single inscriber can make every kind of processor: the press goes in together with the ingredients, and returns to the network when it's done.

## The Inscriber

1. Sneak and right-click the top of the core to place an <ItemLink id="ae2:inscriber" /> there.
2. Open the inscriber, take out any presses, and set the "Automation Access Mode" to [access slots from specific sides](ae2:items-blocks-machines/inscriber.md).
3. Open the core and click the down arrow to store the inscriber. It can run on the ME network's energy, so you don't need any FE.
4. On the [Sides](sides.md) tab, set the top and the right side to **I/O**, and the bottom to **I**. The top leads to the inscriber's top slot, the bottom to its bottom slot, and the right side to the middle slot and the output.

![The sides of the inscriber](assets/sides_inscriber.png)

## The Patterns

Add an <ItemLink id="ae2:pattern_provider" /> to the workshop, then these three processing patterns. The press has to be **in both the inputs and the outputs**, and the product has to be the first output.

| Inputs | Outputs |
|---|---|
| <ItemImage id="ae2:logic_processor_press" /> <ItemImage id="minecraft:gold_ingot" /> Inscriber Logic Press, Gold Ingot | <ItemImage id="ae2:printed_logic_processor" /> <ItemImage id="ae2:logic_processor_press" /> Printed Logic Circuit, Inscriber Logic Press |
| <ItemImage id="ae2:silicon_press" /> <ItemImage id="ae2:silicon" /> Inscriber Silicon Press, Silicon | <ItemImage id="ae2:printed_silicon" /> <ItemImage id="ae2:silicon_press" /> Printed Silicon, Inscriber Silicon Press |
| <ItemImage id="ae2:printed_logic_processor" /> <ItemImage id="minecraft:redstone" /> <ItemImage id="ae2:printed_silicon" /> Printed Logic Circuit, Redstone Dust, Printed Silicon | <ItemImage id="ae2:logic_processor" /> Logic Processor |

You only need one press of each kind in the network. It's used over and over again.

The patterns for calculation and engineering processors work the same way and can go in the same workshop.

You can set up ExtendedAE's extended inscriber like this, too.

## Making More

With this setup, each press has to return before the next craft can start, so more inscribers only help so much. To make more processors, leave the presses in the inscribers:

1. Create a workshop for each kind of circuit and one for printed silicon, each with several inscribers. Leave the inscribers and the sides at their default settings.
2. On the [Supplies](supplies.md) tab, add the press, click "Fill" and enter 1. The press stays in the inscriber and is never taken out. For ExtendedAE's extended inscribers, enter 4.
3. Encode the patterns without the press. For example, a gold ingot as the input and a printed logic circuit as the output.
4. Put the patterns for the finished processors in another workshop.
