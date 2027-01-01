---
navigation:
  parent: index.md
  title: 机位扩容
  icon: ae2:spatial_cell_component_16
  position: 80
---

# 机位扩容

机位决定一个核心能够容纳多少台机器。核心自带 4 个机位。

* **单台机器**：每台占用 1 个机位，与它的速度和升级无关。
* **[整套设备](sets.md)**：选区每 27 格体积占用 1 个机位，不足 27 格的部分按 1 个计算；其中的机器每台占用 1 个机位。两者取较大的一个。

例如，3×3×3 的多方块结构占用 1 个机位。由 5 台机器组成的产线占用 5 个机位。

## 空间组件

点击侧边栏中的 <ItemImage id="ae2:spatial_cell_component_2" scale="0.8" /> 按钮，可以放入空间组件来增加机位。点击组件下方的 “+” 会[取用](core.md#parts)一个：

| 组件 | 每个组件增加的机位 |
|---|---|
| <ItemImage id="ae2:spatial_cell_component_2" /> <ItemLink id="ae2:spatial_cell_component_2" /> | 4 |
| <ItemImage id="ae2:spatial_cell_component_16" /> <ItemLink id="ae2:spatial_cell_component_16" /> | 16 |
| <ItemImage id="ae2:spatial_cell_component_128" /> <ItemLink id="ae2:spatial_cell_component_128" /> | 64 |

每个核心最多放入 64 个组件。放满后仍可放入更大的组件，被替换的组件会返还给你。

组件可以随时取出，但剩余的机位必须足够容纳现有的机器。

机位和组件的数量可以在服务器配置 `appliedworkshops-server.toml` 中更改。
