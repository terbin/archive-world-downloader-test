<p align="center">
  <img src="https://github.com/thearchive-world/archive-world-downloader/blob/main/common/src/main/resources/assets/wdl/wdl.png?raw=true" alt="" width="256" height="256" style="display: block; margin-left: auto; margin-right: auto;">
</p>

# Archive World Downloader (Fabric / NeoForge)

Independent project, forked from [Avanatiker/WorldTools](https://github.com/Avanatiker/WorldTools).

[![Modrinth Downloads](https://img.shields.io/modrinth/dt/wdl?style=for-the-badge&logo=modrinth&label=Modrinth&color=00AF5C)](https://modrinth.com/mod/wdl)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.4-lime?style=for-the-badge&link=https://www.minecraft.net/)](https://www.minecraft.net/)
[![License](https://img.shields.io/badge/License-GPL%20v3-blue?style=for-the-badge&link=https://www.gnu.org/licenses/gpl-3.0.en.html)](https://www.gnu.org/licenses/gpl-3.0.en.html)

Archive World Downloader is a powerful Minecraft mod that allows you to capture and save high-detail snapshots of server worlds
locally.
It empowers you to download comprehensive information, including chunks, entities,
chests, players, statistics, advancements, and detailed metadata.
Archive World Downloader ensures that you can retain an accurate and unaltered representation of the server's world for analysis,
sharing, or backup purposes on your local machine.

<p align="center">
  <a href="https://fabricmc.net/wiki/install"><img src="https://cdn.jonasjones.dev/mod-badges/support-fabric.png" width="150px" alt="Fabric Supported"></a>
  <a href="https://neoforged.net/"><img src="https://cdn.jonasjones.dev/mod-badges/support-neoforge.png" width="150px" alt="NeoForge Supported"></a>
</p>

## Features

- **World Download (_default keybind:_ `F12`)**:
  Initiate a quick download by hitting the `F12` key, which can be altered in the keybind settings.
  Alternatively, you can access the GUI (_default keybind:_ `F10`) via the escape menu.
  The GUI allows you to tailor the capture process according to your requirements.
  Archive World Downloader facilitates the capture of a wide range of crucial elements, ensuring no detail is missed.
    - Chunks: Terrain, biomes and structures
    - Entities: Inventories and attributes of most entities
    - Containers: Contents of all tile entities like chests, shulkers, hoppers, furnaces, brewing stands, droppers,
      dispensers etc...
    - Players: Player positions and inventories
    - Statistics: Full personal player statistics
    - Advancements: Player advancements and progress
    - Special Objects: Maps, Lecterns and Banners
    - Detailed Metadata: Exhaustive capture details like modt, server version, timestamps, and more

- **Easy Access to Saved Worlds**: Your locally captured world save can be found in the single-player worlds list,
  allowing you to load and explore it conveniently.

- **Advanced Configuration**: Archive World Downloader provides a wide range of settings to customize the capture process to your
  needs.
  Select elements to capture, modify game rules, alter entity NBT data, and configure the capture process in detail.

## Getting Started

### Fabric

<p>
  <a title="Fabric API" href="https://www.curseforge.com/minecraft/mc-mods/fabric-api" target="_blank" rel="noopener noreferrer">
    <img src="https://i.imgur.com/Ol1Tcf8.png" alt="" height="50" />
  </a>
  <a title="Fabric Language Kotlin" href="https://minecraft.curseforge.com/projects/fabric-language-kotlin" target="_blank" rel="noopener noreferrer">
    <img src="https://i.imgur.com/c1DH9VL.png" alt="" height="50"/>
  </a>
</p>

1. **Installation**:
    - Install Fabric by following the [Fabric Installation Guide](https://fabricmc.net/wiki/install).
    - Download the latest Fabric version of Archive World Downloader from
      the [releases page](https://github.com/thearchive-world/archive-world-downloader/releases)
    - Place the Archive World Downloader Fabric mod JAR file in the "mods" folder of your Fabric installation.

2. **Prerequisites**: Make sure you have the following mods installed:
    - [Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api)
    - [fabric-language-kotlin](https://www.curseforge.com/minecraft/mc-mods/fabric-language-kotlin)
    - [YetAnotherConfigLib](https://modrinth.com/mod/yacl)
    - [Mod Menu](https://modrinth.com/mod/modmenu)

### NeoForge

1. **Installation**:
    - Install NeoForge by following the [NeoForge installer instructions](https://neoforged.net/).
    - Download the latest NeoForge version of Archive World Downloader from
      the [releases page](https://github.com/thearchive-world/archive-world-downloader/releases)
    - Place the Archive World Downloader NeoForge mod JAR file in the "mods" folder of your NeoForge installation.

2. **Prerequisites**: Make sure you have the following mods installed:
    - [Kotlin for NeoForge](https://www.curseforge.com/minecraft/mc-mods/kotlin-for-forge)
    - [YetAnotherConfigLib](https://modrinth.com/mod/yacl)

### Usage

1. **Download**:
    - Enable capture mode: Hit `F12` the GUI (on ESC menu) or `/wdl capture` to start capturing data.
    - Play the game normally while Archive World Downloader downloads the all data. You need to open containers like chests to capture
      their contents.
    - Save captured data: Hit `F12` the GUI (on ESC menu) or `/wdl capture` again to stop capturing data and save the world.
2. **Access Downloaded World**: Your downloaded world can be found in the single-player worlds list.

### File Structure

After capturing data, Archive World Downloader creates the following files in the world directory's folder:

- `Capture Metadata.md`: Contains detailed information about the capture process itself.

- `Dimension Tree.txt`: Provides a tree of all dimension folder paths of the server, not just the downloaded ones.

- `Player Entry List.csv`: Lists all players that were online during the capture including all known metadata.

## Supported Languages

For the best user experience, Archive World Downloader is available in the following languages:

- German
- English (Pirate)
- English (United States)
- French (Canada)
- French (France)
- Dutch (Belgium)
- Dutch (Netherlands)
- Nynorsk (Norwegian)
- Norwegian (Norway)
- Portuguese (Brazil)
- Portuguese (Portugal)
- Russian

## Contributing

Contributions are welcome!
Please read our [Code of Conduct](https://github.com/thearchive-world/archive-world-downloader/blob/main/CODE_OF_CONDUCT.md)
and [Contributing Guidelines](https://github.com/thearchive-world/archive-world-downloader/blob/main/CONTRIBUTING.md) before submitting a
Pull Request.

1. Fork the repository and clone it to your local machine.  
   `git clone https://github.com/thearchive-world/archive-world-downloader`
2. Create a new branch for your feature.  
   `git checkout -b my-new-feature`
3. Make your changes and commit them to your branch.  
   `git commit -am 'Add some feature'`
4. Push your changes to your fork.  
   `git push origin my-new-feature`
5. Open a Pull Request in this repository.
6. Your Pull Request will be reviewed and merged as soon as possible.
7. Wait for the next release to see your changes in action!

## Building

1. Once forked and cloned, run `./gradlew build` to build the mod for both mod loaders.
2. IntelliJ IDEA will generate run configurations for both mod loaders that can be used to run the mod in a test
   environment.
3. The Fabric mod JAR file can be found in `fabric/build/libs` and the NeoForge mod JAR file in `neoforge/build/libs`.

## ToDo

### Fixes 
- Fix statistics not updated on stop because the packet answer is not received before the world is saved
- Fix on capture switch config button functionality in capture gui
- Dimension, XP, selected item slot, player game type, is not saved to player nbt in level.dat
- EntityLoadable
- Better rendering

### Features
- Capture Mode: Choose between two capture modes: Full and Incremental. The Full mode captures all data from the server, while the Incremental mode only captures data that has changed since the last capture.
- Save server datapack to the downloaded world
- Save more entity data (NBT) like trades etc.
- Live statistics: Data usage, time elapsed, etc.

## License

Archive World Downloader is distributed under
the [GNU General Public License v3.0](https://github.com/thearchive-world/archive-world-downloader/blob/main/LICENSE.md).

---

**Disclaimer:** Archive World Downloader is not affiliated with Mojang Studios. Minecraft is a registered trademark of Mojang Studios.
Use of the Archive World Downloader software is subject to the terms outlined in the license agreement.
