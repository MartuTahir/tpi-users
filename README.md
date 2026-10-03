# TPI

Este proyecto es parte del Trabajo Práctico Integrador (TPI) realizado durante el año 2026, 
de la asignatura Programación IV y Metodología de Sistemas II de la carrera 
"Tecnicatura Universitaria en Programación" de la 
"Universidad Tecnológica Nacional - Facultad Regional Córdoba".


## Access history: location of a login (HU #4068)

Every successful login is recorded in `login_history` (date, IP, user agent).
The country and city are derived from the IP with a **local** database, so the
IP never leaves the platform. It is optional: without the file the service
starts and works as always, and the location is simply left empty.

```bash
./scripts/download-geo-db.sh                 # downloads geo-data/dbip-city-lite.mmdb (~120 MB)
APP_GEO_DATABASE_PATH=$(pwd)/geo-data/dbip-city-lite.mmdb   # tell the service where it is
```

- The file is **not committed** (`geo-data/` is git-ignored). In Docker, mount
  it as a volume and point `APP_GEO_DATABASE_PATH` at it.
- It is published monthly. To update it, run the script again and restart: no
  code changes.
- Any `.mmdb` city database works (MaxMind GeoLite2 uses the same format).
- `MmdbGeoLocatorTest` runs only where the file exists; the rest of the suite
  does not need it.

Geolocation by [DB-IP](https://db-ip.com), licensed
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Keep this
attribution in the docs and next to any screen that shows the location.
