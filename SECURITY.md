# Security Policy

## Supported versions

Archive World Downloader provides security fixes for:

- The latest released build on each currently-supported Minecraft version. See [Modrinth versions](https://modrinth.com/mod/wdl/versions) for the full list.
- Older Minecraft branches receive security fixes on a best-effort basis as part of regular maintenance releases. Feature work and non-security bug fixes are not backported.

If you are running an older build of WDL for a still-supported Minecraft version, please update before reporting; the issue may already be fixed.

## Reporting a vulnerability

Please report security vulnerabilities **privately** via [GitHub Security Advisories](https://github.com/thearchive-world/archive-world-downloader/security/advisories/new). This opens a private discussion between you and the maintainers.

Do **not** report vulnerabilities through:

- Public GitHub issues
- GitHub Discussions
- Modrinth or CurseForge comments
- Discord, Reddit, or other public channels

### What to include

- WDL version, Minecraft version, and mod loader (Fabric / NeoForge / Quilt)
- A description of the vulnerability and its impact
- Steps to reproduce, as minimal as possible
- Any logs, crash reports, or proof-of-concept files

### What to expect

- An acknowledgment of your report within roughly one week.
- An initial assessment and a planned remediation timeline within roughly two weeks.
- A coordinated-disclosure window once a fix is ready, typically 14 to 30 days. We will credit you in the release notes unless you ask us not to.

This is a community-maintained project. Response times are best-effort.

## Scope

In scope:

- Vulnerabilities in WDL's handling of network packets from a remote server (for example, crafted packets causing remote code execution, denial of service, or memory corruption on the client).
- Vulnerabilities in WDL's parsing of world data, NBT, or other server-supplied content (for example, NBT bombs, decompression bombs, or path traversal during save).
- Vulnerabilities in WDL's configuration or save-file loading.
- Vulnerabilities in WDL-supplied integrations with other mods or services.

Out of scope:

- Vulnerabilities in Minecraft itself, in Fabric, NeoForge, or Quilt, or in third-party mods loaded alongside WDL; please report those upstream.
- Vulnerabilities in the Modrinth or CurseForge platforms; please report those to the respective platform.
- Build supply-chain issues should be reported to the respective platform (Modrinth, CurseForge, GitHub).
- "WDL lets users download a world" is not a vulnerability. The mod's stated purpose is downloading the world data that the server already streams to the player.
