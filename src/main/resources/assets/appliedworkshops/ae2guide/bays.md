---
navigation:
  parent: index.md
  title: Machine Bays
  icon: ae2:spatial_cell_component_16
  position: 80
---

# Machine Bays

Bays decide how many machines a core can hold. A new core has 4 of them.

* **Single machines** take up 1 bay each, no matter how fast or upgraded they are.
* **[Sets](sets.md)** take up 1 bay for every 27 blocks of volume, rounded up, or 1 bay for every machine inside, whichever is more.

For example, a 3×3×3 multiblock takes up 1 bay, and a production line of 5 machines takes up 5.

## Spatial Components

Click the <ItemImage id="ae2:spatial_cell_component_2" scale="0.8" /> button in the sidebar to add bays with spatial components. Click the "+" below a component to [add one](core.md#parts):

| Component | Bays for each |
|---|---|
| <ItemImage id="ae2:spatial_cell_component_2" /> <ItemLink id="ae2:spatial_cell_component_2" /> | 4 |
| <ItemImage id="ae2:spatial_cell_component_16" /> <ItemLink id="ae2:spatial_cell_component_16" /> | 16 |
| <ItemImage id="ae2:spatial_cell_component_128" /> <ItemLink id="ae2:spatial_cell_component_128" /> | 64 |

A core holds up to 64 components. When it's full, you can still add larger ones, and the smaller ones they replace are returned to you.

You can take components back at any time, as long as there are still enough bays for the machines in the core.

The number of bays and components can be changed in the server config, `appliedworkshops-server.toml`.
