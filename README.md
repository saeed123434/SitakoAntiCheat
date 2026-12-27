# SitakoAntiCheat

> Progressive physics-predicted and statistical AntiCheat for Paper 1.20.1 Survival (0/10 -> 5/10 setback -> 10/10 kick).

**Version:** `1.0.0` · **Platform:** `Paper 1.20+` · **Java:** `17+` · **Source Files:** `13 main / 1 test`

---

## How It Works

Monitors player movement, combat, and block interactions in real time using progressive violation scoring (`0/10` to `10/10`). Low scores log silent telemetry, mid-tier violations (`5/10`) trigger clean rubber-band setbacks without false-kicking laggy players, and sustained violations (`10/10`) execute automatic staff alerts and kicks.

## Key Features

- Progressive violation pipeline (`0/10` warn -> `5/10` hard setback -> `10/10` automatic kick).
- Physics-predicted movement validation and statistical combat/reach heuristics.
- Staff toggleable alert notifications and live violation inspection via `/ac`.

## Commands

| Command | Usage | Description |
| :--- | :--- | :--- |
| `/ac` | `/ac [gui|alerts|profile|logs|reset|testmode|reload]` | SitakoAntiCheat admin control panel, alerts, profile & logs |

## Permissions

| Permission Node | Default | Description |
| :--- | :---: | :--- |
| `sitakoac.alerts` | `op` | Receive live anticheat alerts and toggle /ac alerts |
| `sitakoac.profile` | `op` | Inspect player VL profiles and violation logs |
| `sitakoac.admin` | `op` | Open /ac gui, toggle checks, switch enforcement modes, reset VLs, and reload |
| `sitakoac.bypass` | `false` | Optional bypass permission (only active when settings.bypass-permission-enabled is true) |

## Configuration & Integrations

- SQLite (`data.db` / WAL mode)
- Optional integrations: `SitakoRanks`, `SitakoModerate`, `SitakoItems`, `SitakoElevator`
- `config.yml` sections: `settings`, `messages`, `checks`

## Build & Installation

```bash
mvn clean package
```

1. Copy the compiled JAR from `target/` into your server's `plugins/` folder.
2. Restart the server to generate default configuration files.

---

*Part of the **TakoMC / Sitako** custom Minecraft plugin suite.*
