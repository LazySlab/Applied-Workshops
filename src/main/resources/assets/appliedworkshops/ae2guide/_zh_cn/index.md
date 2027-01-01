---
navigation:
  title: 应用工坊
  icon: core
  position: 90
---

# 应用工坊

<GameScene zoom="4" background="transparent">
  <ImportStructure src="assets/network.snbt" />
  <BlockAnnotation x="3" y="0" z="0" color="#b488ff">
    ME 机房核心：连接到 ME 网络。机器需要 FE 时，将能量线缆连接到它的任意一面
  </BlockAnnotation>
  <DiamondAnnotation pos="3.5 1.5 0.5" color="#ffffff">
    放置在这里的机器可以收进核心
  </DiamondAnnotation>
  <IsometricCamera yaw="195" pitch="30" />
</GameScene>

<ItemLink id="core" /> 可以将许多台机器收进一个方块中。机器仍会正常工作，但不再需要线缆和管道：核心会送入原料、供应能量，并将产物送回 ME 网络。

## 三步上手

<FloatingImage src="assets/production.png" align="right" />

1. 放置核心，将它连接到 ME 网络。如果机器需要 FE，再将能量线缆连接到核心的任意一面。
2. 右键点击核心，依次 Shift 点击物品栏中的机器（A）、<ItemLink id="ae2:pattern_provider" />（B）和编码好的 <ItemLink id="ae2:processing_pattern" />（C）。它们会放到图中字母相同的位置。
3. 在终端中请求合成。

## 接下来

* 要取回机器，再次 Shift 点击它。
* 要放入另一种机器，先点击 “新建”，让它使用单独的[车间](core.md#workshops)。
* 新的核心可以放入 4 台机器。要放入更多，参见[机位扩容](bays.md)。
* 不需要合成任务，只想让机器一直生产，参见[持续生产](automatic.md)。
* 蜂箱、多方块结构和整条产线，参见[工坊框选工具](structures.md)。
* 机器没有工作，参见[状态与常见问题](questions.md)。

<br clear="all" />

## 目录

<SubPages icons={true} />
