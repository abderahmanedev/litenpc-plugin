<div align="center">
  <h1>LiteNPC</h1>
  <p>Super-lightweight packet-based NPC plugin for PaperMC servers, powered by <strong>PacketEvents</strong>.</p>
  <p>
    <img src="https://img.shields.io/badge/Paper-1.21%2B-00AEEF?style=for-the-badge" alt="Paper 1.21+" />
    <img src="https://img.shields.io/badge/Dependency-PacketEvents-5865F2?style=for-the-badge" alt="PacketEvents" />
    <img src="https://img.shields.io/badge/Java-21%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 21+" />
    <img src="https://img.shields.io/github/license/abderahmanedev/litenpc-plugin?style=for-the-badge" alt="License" />
    <img src="https://img.shields.io/github/v/release/abderahmanedev/litenpc-plugin?style=for-the-badge&label=Release" alt="Latest Release" />
  </p>
</div>

---

## Overview

**LiteNPC** is a lightweight packet-based NPC plugin powered by **PacketEvents**, allowing server administrators to create, customize, animate, and manage interactive NPCs with minimal server overhead.

## Features

- **Packet-Based Architecture:** Uses PacketEvents to handle NPCs efficiently without heavy entity overhead.
- **Full Appearance & Behavior Control:** Supports skins, renaming (including spaced names), poses, seat offsets, equipment, animations, and look-close behavior.
- **Multi-Line Holograms:** Add and clear text lines above NPCs (`addline` / `clearlines`).
- **Interactive Commands:** Attach custom actions/commands to NPCs (`cmd`).
- **Optional PlaceholderAPI Support:** Integrates with **PlaceholderAPI** when installed.

## Requirements & Dependencies

| Dependency | Status | Notes |
| :--- | :--- | :--- |
| **Paper** | Required | API version `1.21+` |
| **PacketEvents** | Required | Must be installed in `plugins/` for LiteNPC to load |
| **Java** | Required | Java `21+` *(verify exact target in your build file)* |
| **PlaceholderAPI** | Optional | Soft dependency for placeholder support |

## Commands

**Base command:** `/npc` (alias: `/litenpc`)

| Subcommand | Purpose |
| :--- | :--- |
| `create` | Create a new NPC |
| `select` | Select an existing NPC to edit |
| `remove` | Remove an NPC |
| `list` | List all created NPCs |
| `tp` | Teleport to an NPC |
| `movehere` | Move the selected NPC to your location |
| `skin` | Set or update the NPC skin |
| `rename` | Rename the NPC |
| `addline` | Add a text line above the NPC |
| `clearlines` | Clear all text lines above the NPC |
| `lookclose` | Toggle/configure look-at-player behavior |
| `equip` | Equip items or armor on the NPC |
| `cmd` | Configure click commands for the NPC |
| `pose` | Change the NPC pose |
| `seat-offset` | Adjust vertical seat offset |
| `anim` | Play or manage NPC animations |
| `reload` | Reload plugin configuration/data |

## Permissions

| Permission | Description | Default |
| :--- | :--- | :--- |
| `litenpc.admin` | Allows full management of LiteNPCs | `op` |

## Installation

1. Install **PacketEvents** into your server's `plugins/` folder *(required)*.
2. *(Optional)* Install **PlaceholderAPI** if you want placeholder support.
3. Download the latest `LiteNPC` `.jar` from the [Releases](https://github.com/abderahmanedev/litenpc-plugin/releases) page and place it inside `plugins/`.
4. Restart the server and run `/npc list` or `/npc create` in-game to get started.

## Building from Source

```powershell
git clone [https://github.com/abderahmanedev/litenpc-plugin.git](https://github.com/abderahmanedev/litenpc-plugin.git)
cd litenpc-plugin
```

- **Gradle:** `.\gradlew.bat clean build` (output in `build/libs/`)
- **Maven:** `mvn clean package` (output in `target/`)

## Author

**Abderrahmane** ([@abderahmanedev](https://github.com/abderahmanedev))  
Automation & Industrial Computing Engineering Student - University of Mohamed Khider Biskra, Algeria

- **Instagram:** [@eng_abderrahmane](https://www.instagram.com/eng_abderrahmane)
- **Email:** eng.abderahmane.dev@gmail.com
