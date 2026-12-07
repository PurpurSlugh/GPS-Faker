# Fake GPS 📍

App Android per impostare una posizione GPS finta ovunque nel mondo e **camminarci** con un joystick flottante che resta sopra le altre app.

## Funzioni
- Mappa OpenStreetMap (nessuna API key): tieni premuto o trascina il segnaposto per scegliere il punto
- Ricerca per indirizzo ("Colosseo, Roma") o coordinate ("45.88, 8.73")
- Teletrasporto istantaneo mentre è attiva
- Joystick flottante trascinabile, usabile dentro qualsiasi app
- 5 velocità: camminata, corsa, bici, auto, turbo
- Leggero "rumore" GPS, velocità e direzione realistiche
- Notifica con pulsanti Joystick / Ferma

## Compilare
1. Apri la cartella `FakeGPS` con **Android Studio** (File → Open). Scaricherà Gradle e le dipendenze da solo.
2. Collega il telefono con il debug USB attivo e premi ▶ Run, oppure Build → Build APK(s).

## Configurare il telefono (una volta sola)
1. **Impostazioni → Info telefono → tocca 7 volte "Numero build"** per attivare le Opzioni sviluppatore.
2. **Opzioni sviluppatore → "Seleziona app di posizione fittizia" → Fake GPS.**
3. Apri l'app, concedi posizione e notifiche, poi premi **Joystick** e concedi "mostra sopra altre app".

## Uso
Scegli il punto → **▶ Avvia** → compare il joystick → apri Google Maps (o altro) e cammina.
Per tornare alla posizione reale: **■ Ferma** (dall'app o dalla notifica).

## Note
- Alcune app (giochi come Pokémon GO, app bancarie) rilevano le posizioni fittizie e possono bloccarle o bannare l'account.
- Se Google Maps "salta" alla posizione vera, disattiva Wi‑Fi scanning / "Precisione posizione Google" nelle impostazioni di localizzazione.
