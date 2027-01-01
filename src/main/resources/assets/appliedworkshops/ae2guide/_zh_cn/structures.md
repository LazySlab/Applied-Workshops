---
navigation:
  parent: index.md
  title: 工坊框选工具
  icon: selection_tool
  position: 40
item_ids:
  - selection_tool
---

# 工坊框选工具

<ItemImage id="selection_tool" scale="4" />

工坊框选工具可以将世界中的一片区域收进 <ItemLink id="core" />。它既可以搬走一整座多方块结构或一条产线，也可以一次收进许多台单独的机器。

## 框选

* 右键点击方块，选区会扩大到包含它。点击设备的两个对角，就可以框住整个设备。角上没有方块时，请依次点击最外侧的方块。
* 点击已成形的多方块结构或合成 CPU，通常会直接框住整个结构。
* 潜行并右键点击，可以撤销上一次点击。按住不放，则会清空整个选区。

最远可以点击 64 格外的方块。选区每边最长 18 格。

可以单独收进核心的机器会标为粉色。无法搬走的方块会标为红色，原因会显示在准星下方。

## 收进核心

框选完成后，主手拿着框选工具右键点击核心，然后点击两个按钮中的一个。每根框选工具记录各自的选区。选区和核心可以在不同的维度。

![收成 1 套，或收成 3 台](assets/choose.png)

<Row gap="20">
  <Column>
    收成 1 套
    <GameScene zoom="3" background="transparent">
      <ImportStructure src="assets/multiblock.snbt" />
      <BoxAnnotation min="0 0 0" max="3 3 3" color="#c088f5" thickness="0.06" alwaysOnTop={true}>
        27 个方块一同收进核心，占用 1 个机位
      </BoxAnnotation>
      <IsometricCamera yaw="195" pitch="30" />
    </GameScene>
  </Column>
  <Column>
    收成 3 台
    <GameScene zoom="3" background="transparent">
      <ImportStructure src="assets/row.snbt" />
      <BlockAnnotation x="0" y="1" z="0" color="#ff8ced">
        收进核心，占用 1 个机位
      </BlockAnnotation>
      <BlockAnnotation x="1" y="1" z="0" color="#ff8ced">
        收进核心，占用 1 个机位
      </BlockAnnotation>
      <BlockAnnotation x="2" y="1" z="0" color="#ff8ced">
        收进核心，占用 1 个机位
      </BlockAnnotation>
      <IsometricCamera yaw="195" pitch="30" />
    </GameScene>
  </Column>
</Row>

**收成 1 套** 会收进选区中的所有方块，并保持它们的相对位置。适合多方块结构、种有作物的水培床、连接着扩容盒的蜂箱，以及自带管道的产线。收好后需要设置它的[进出面](sets.md#sides)，才会开始工作。

**收成 3 台** 只会收进选区中的机器，漏斗、箱子等其他方块会留在原地。适合互不相连的一排机器。

按钮上会显示整套设备占用的[机位](bays.md)，单独的机器每台占用 1 个。

如果当前车间中没有同种机器，打开核心时会自动换到一个空车间。要放入其他车间，请先在左侧的列表中点击它，再点击按钮。

## 放回世界

整套设备的图标四角带有蓝色标记。选中它以后，可以用两种方式放回：

* **放回原处**：放回收进前的位置，你不需要在附近。那里必须是空的，但草、雪、花和水不会造成阻挡。
* **换地方放**：需要在物品栏中携带框选工具。点击后，世界中会显示设备的轮廓。右键点击放置，潜行并右键点击取消。设备的朝向无法改变。

## 无法搬走的方块

只要选区中有一个方块无法搬走，就不能收成 1 套。常见的有：

* 基岩等无法破坏的方块，以及刷怪笼和紫水晶母岩等不允许搬走的方块。
* 其他玩家的机器，以及受领地保护的方块。
* 会流出选区的水和熔岩，以及依附在选区外方块上的花和作物。请将旁边的方块也框入选区。
* 没有框选完整的多方块结构，以及与选区外的抽屉相连的抽屉控制器。
* Pipez、LaserIO、XNet 和 Refined Storage 的管道和线缆，以及机械动力的传送带。漏斗，以及 Mekanism、Ender IO 和现代工业化的管道可以正常收进核心。
* Productive Bees 中没有安装模拟升级的蜂箱，因为其中的蜜蜂会飞离。
* 生物和物品展示框。

掉落在地上的物品会留在原地。

## 配方

<RecipeFor id="selection_tool" />
