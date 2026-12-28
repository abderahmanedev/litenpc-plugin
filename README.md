<div align="center">
  <h1>LiteNPC</h1>
  <p>A lightweight PaperMC plugin for creating and managing custom NPCs with animations and spaced name support.</p>
  <p>
    <img src="https://img.shields.io/badge/Paper-26.3-00AEEF?style=for-the-badge" alt="Paper 26.3" />
    <img src="https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white" alt="Java 21" />
    <img src="https://img.shields.io/github/license/abderahmanedev/litenpc-plugin?style=for-the-badge" alt="License" />
    <img src="https://img.shields.io/github/v/release/abderahmanedev/litenpc-plugin?style=for-the-badge&label=Release" alt="Latest Release" />
  </p>
</div>

---

## Overview

**LiteNPC** provides a clean, lightweight way to spawn and control custom NPCs on PaperMC servers with minimal overhead.

## Features

- **NPC Command Handling:** Structured command interface for creating and managing NPCs in-game.
- **Animation Support:** Built-in support for NPC animations and behavior updates.
- **Spaced Name Support:** Handles NPC display names that include spaces reliably.
- **Lightweight Design:** Focused on clean execution for PaperMC environments.

## Requirements

- **Server Software:** Paper *(check `build.gradle` or `pom.xml` for the exact Paper API version)*
- **Java:** `21+` *(check your build configuration if a newer JDK is targeted)*

## Installation

1. Download the latest `.jar` from the [Releases](https://github.com/abderahmanedev/litenpc-plugin/releases) tab.
2. Place it inside your server's `plugins/` folder.
3. Restart the server and configure your NPCs using the plugin commands.

## Building from Source

```powershell
git clone [https://github.com/abderahmanedev/litenpc-plugin.git](https://github.com/abderahmanedev/litenpc-plugin.git)
cd litenpc-plugin
```

- **If using Gradle:** `.\gradlew.bat clean build` (output in `build/libs/`)
- **If using Maven:** `mvn clean package` (output in `target/`)

## Author

**Abderrahmane** ([@abderahmanedev](https://github.com/abderahmanedev))  
Automation & Industrial Computing Engineering Student - University of Mohamed Khider Biskra, Algeria

- **Instagram:** [@eng_abderrahmane](https://www.instagram.com/eng_abderrahmane)
- **Email:** eng.abderahmane.dev@gmail.com
