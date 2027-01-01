---
navigation:
  parent: index.md
  title: 示例：处理器自动化
  icon: ae2:logic_processor
  position: 100
---

# 示例：处理器自动化

在 AE2 的[处理器自动化](ae2:example-setups/processor-automation.md)中，需要使用五台压印器和多个子网。将压印器收进核心后，只需要一台就可以制作所有种类的处理器：压印模板会与原料一同送入，用完后再送回网络。

## 压印器

1. 潜行并右键点击核心的顶面，将 <ItemLink id="ae2:inscriber" /> 放置在核心上方。
2. 打开压印器，取出其中的压印模板，并将 “自动化访问模式” 设为[允许自动化从特定面访问对应槽](ae2:items-blocks-machines/inscriber.md)。
3. 打开核心，点击向下箭头将压印器收进车间。它可以使用 ME 网络的能量，不需要连接 FE。
4. 在[进出面](sides.md)页中，将上面和右面设为 **I/O**，下面设为 **I**。上面对应压印器上方的槽位，下面对应下方的槽位，右面对应中间的槽位和产物。

![压印器的进出面](assets/sides_inscriber.png)

## 样板

为车间放入一个 <ItemLink id="ae2:pattern_provider" />，然后放入以下三张处理样板。压印模板需要**同时写在输入和输出中**，并将产物写在输出的第一格。

| 输入 | 输出 |
|---|---|
| <ItemImage id="ae2:logic_processor_press" /> <ItemImage id="minecraft:gold_ingot" /> 逻辑压印模板、金锭 | <ItemImage id="ae2:printed_logic_processor" /> <ItemImage id="ae2:logic_processor_press" /> 逻辑电路板、逻辑压印模板 |
| <ItemImage id="ae2:silicon_press" /> <ItemImage id="ae2:silicon" /> 硅压印模板、硅 | <ItemImage id="ae2:printed_silicon" /> <ItemImage id="ae2:silicon_press" /> 硅板、硅压印模板 |
| <ItemImage id="ae2:printed_logic_processor" /> <ItemImage id="minecraft:redstone" /> <ItemImage id="ae2:printed_silicon" /> 逻辑电路板、红石粉、硅板 | <ItemImage id="ae2:logic_processor" /> 逻辑处理器 |

每种压印模板只需要在网络中存放一个，就可以重复使用。

运算处理器和工程处理器的样板可以用同样的方式编写，并放入同一个车间。

ExtendedAE 的扩展压印器也可以使用这种设置。

## 提高产量

使用上述方法时，压印模板送回后才能开始下一次加工，因此增加压印器的作用有限。如果需要更高的产量，可以让压印模板留在机器中：

1. 为每种电路板和硅板各新建一个车间，并放入多台压印器。压印器和进出面都保持默认设置。
2. 在[常驻供料](supplies.md)页中放入对应的压印模板，点击 “填满” 并填写 1。压印模板会一直留在机器中，不会被取走。ExtendedAE 的扩展压印器则填写 4。
3. 在样板中只写入原料，不写入压印模板。例如，输入金锭，输出逻辑电路板。
4. 将制作处理器的样板放入另一个车间。
