# TPI

Este proyecto es parte del Trabajo Práctico Integrador (TPI) realizado durante el año 2026, 
de la asignatura Programación IV y Metodología de Sistemas II de la carrera 
"Tecnicatura Universitaria en Programación" de la 
"Universidad Tecnológica Nacional - Facultad Regional Córdoba".


## Access history: location of a login (HU #4068)

Every successful login is recorded in `login_history` (date, IP, user agent).
The country and city are derived from the IP with a **local** DB-IP Lite
database, so the IP never leaves the platform.

**Nobody has to run anything.** Once the service is up it downloads the
database by itself if it is missing, and renews it when it is older than 30
days, on a thread of its own: it never delays startup or a login. Until the
file exists the location is simply left empty, and if a download fails the
service logs a warning and retries on the next check.

| Variable | Default | Meaning |
|---|---|---|
| `APP_GEO_DATABASE_PATH` | `geo-data/dbip-city-lite.mmdb` | Where the file lives. Mount a volume here to keep it across restarts; without one it is downloaded again on each start (about 120 MB). |
| `APP_GEO_AUTO_DOWNLOAD` | `true` | `false` to never download. Then place a `.mmdb` file at the path yourself, or leave the location empty. |
| `APP_GEO_REFRESH_AFTER` | `P30D` | Age after which the file is renewed. DB-IP publishes monthly. |
| `APP_GEO_CHECK_EVERY` | `PT24H` | How often the age is checked. |

- The service needs outbound HTTPS to `download.db-ip.com`. Only the public
  database is downloaded; no IP is ever sent.
- The file is **not committed** (`geo-data/` is git-ignored).
- A downloaded file replaces the old one only after it passes a check, so a
  failed or truncated download never breaks a working database.
- On Windows a renewal cannot overwrite the file while the service has it
  open: delete `geo-data/dbip-city-lite.mmdb` and restart. Linux containers,
  where this is deployed, are not affected.
- `./scripts/download-geo-db.sh` still downloads it by hand, e.g. for a machine
  with `APP_GEO_AUTO_DOWNLOAD=false`.
- Tests never download it. `MmdbGeoLocatorTest` and `LoginHistoryGeoIT` run only
  where the file exists.

Geolocation by [DB-IP](https://db-ip.com), licensed
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Keep this
attribution in the docs and next to any screen that shows the location.
