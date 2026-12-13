# Sirius Prácticas

App Android para la tablet del barco Sirius (Escola Nàutica Sirius, Cullera).

- Lee el AIS del em-trak B100 a través del conversor Elfin EW41 (WiFi `EW41B_6D22`, `10.10.100.254:9999`).
- Graba siempre todo el NMEA en bruto y la ruta del barco.
- Detecta las prácticas (al navegar a más de 1,5 nudos) o se inician/terminan con un botón.
- Envía cada práctica por 4G a `https://sirius.reservanautica.es/api/ais/salidas`
  (multipart: `bruto` .nmea, `ruta` .gpx, `resumen` JSON con uid y SHA-256), con cola y reintentos.
- Mapa con el Sirius y los barcos AIS (OpenStreetMap + marcas de OpenSeaMap).

La clave AIS (`rna_…`) se escribe en **Ajustes** de la app; no está en el código.

## Compilar

Cada push a `main` compila el APK con GitHub Actions y lo publica en **Releases**.
El APK va firmado siempre con la misma clave (`firma/sirius.jks`), así que las versiones nuevas
se instalan encima de la anterior sin perder las prácticas guardadas.
