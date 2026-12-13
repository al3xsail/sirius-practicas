# Sirius Prácticas

App Android para la tablet del barco Sirius (Escola Nàutica Sirius, Cullera).

- Lee el AIS del em-trak B100 a través del conversor Elfin EW41 (WiFi `EW41B_6D22`, `10.10.100.254:9999`).
- Graba siempre todo el NMEA en bruto y la ruta del barco.
- Detecta las prácticas (al navegar a más de 1,5 nudos) o se inician/terminan con un botón.
- Envía cada práctica por 4G a `https://sirius.reservanautica.es/api/ais/salidas`
  (multipart: `bruto` .nmea, `ruta` .gpx, `resumen` JSON con uid y SHA-256), con cola y reintentos.
- Batimetría oficial de la UE (EMODnet, CC BY 4.0) como mapa base, con isobatas vectoriales de 2, 5, 10, 20, 30,
  50, 100… m calculadas de la rejilla EMODnet (`assets/isobatas.json`, `assets/profundidad.bin`), fondo aproximado
  en la posición del barco y aviso de poco fondo (< 3 m navegando).
- Mapa con el Sirius y los barcos AIS sobre la **carta náutica 475 del IHM** (Del río Bullent al cabo Cullera,
  1:50 000) georreferenciada y sin conexión (`app/src/main/assets/carta475.mbtiles`), con OpenStreetMap y
  OpenSeaMap fuera de la carta. Al tocar un barco: nombre, MMSI, velocidad, rumbo, distancia, demora, CPA y TCPA.
  La carta es propiedad del Instituto Hidrográfico de la Marina: uso interno a bordo, no distribuir.

La clave AIS (`rna_…`) se escribe en **Ajustes** de la app; no está en el código.

## Compilar

Cada push a `main` compila el APK con GitHub Actions y lo publica en **Releases**.
El APK va firmado siempre con la misma clave (`firma/sirius.jks`), así que las versiones nuevas
se instalan encima de la anterior sin perder las prácticas guardadas.
