# SitakoBuildCreative

> Building-only Custom Creative mode for Paper 1.20.1 with SQLite inventory separation, zero-drop block ledger, and anti-abuse protection.

**Version:** `1.0.0` · **Platform:** `Paper 1.20+` · **Java:** `17+` · **Source Files:** `9 main / 1 test`

---

## How It Works

Lets trusted builders toggle `/buildcreative` in Survival without risking economy leakage. Entering Creative snapshots and isolates the player's Survival inventory in SQLite, records every placed Creative block in a zero-drop block ledger so breaking them later yields no survival loot, and blocks item drops, container transfers, and illegal block placements.

## Key Features

- Strict SQLite-backed Survival vs Creative inventory separation.
- Zero-drop Creative block ledger preventing infinite resource farming.
- Anti-abuse policy engine blocking container access, item drops, and blacklisted items.

## Commands

| Command | Usage | Description |
| :--- | :--- | :--- |
| `/buildcreative` | `/buildcreative [survival|creative|grant|revoke|we|forcesurvival|list|info|reload]` | Toggle between Survival and Building-Only Custom Creative, or manage builder grants & WorldEdit |

## Permissions

| Permission Node | Default | Description |
| :--- | :---: | :--- |
| `sitakobuildcreative.use` | `false` | Allows toggling between Survival and Building-Only Custom Creative |
| `sitakobuildcreative.worldedit` | `false` | Grants safe building-only WorldEdit access while inside Build Creative |
| `sitakobuildcreative.admin` | `op` | Allows granting, revoking, toggling WorldEdit, inspecting, and managing Build Creative players |
| `sitakobuildcreative.bypass` | `false` | Optional full bypass of Build Creative restrictions (not recommended for builders) |

## Configuration & Integrations

- SQLite (`data.db` / WAL mode)
- `config.yml` sections: `prefix`, `actionbar`, `worldedit`, `session`, `block-ledger`, `blocked-items`, `blocked-item-suffixes`, `blocked-break-blocks`, `blocked-commands`

## Build & Installation

```bash
mvn clean package
```

1. Copy the compiled JAR from `target/` into your server's `plugins/` folder.
2. Restart the server to generate default configuration files.

---

*Part of the **TakoMC / Sitako** custom Minecraft plugin suite.*
