# MicLive – Handy als Mikrofon über Bluetooth

Android-App, die das Mikrofon des Telefons aufnimmt und das Signal **live** an einen
verbundenen Bluetooth-Lautsprecher weitergibt. Gedacht als improvisierte Beschallung:
Handy in die Hand nehmen, reden, Ton kommt aus der Box.

## Funktionen

- **Live-Loopback** vom Mikrofon auf den Bluetooth-Ausgang, Start/Stopp mit einem Tipp
- **Vordergrund-Dienst**, damit die Übertragung weiterläuft, wenn das Display aus ist oder
  eine andere App im Vordergrund steht – inklusive Stopp-Aktion in der Benachrichtigung
- **Zwei Übertragungsmodi**
  - *A2DP (Lautsprecher)*: normaler Medienpfad, volle Bandbreite, funktioniert mit jeder
    Bluetooth-Box – bauartbedingt rund 150–250 ms Verzögerung
  - *SCO (Headset)*: Telefonie-Link mit deutlich geringerer Verzögerung, dafür Schmalband-Mono
    und nur mit Bluetooth-**Headsets** (Geräte mit Mikrofonprofil) nutzbar
- **Gerätewahl**: konkrete Ausgabe erzwingen oder Android entscheiden lassen
- **Pegel**: Verstärkung 0,2×–6×, Stummschaltung, Live-Aussteuerungsanzeige mit Clipping-Warnung
- **Latenzprofile** (Niedrig / Ausgewogen / Stabil) über die Puffergröße
- **Signalverarbeitung**: Rausch-, Echounterdrückung und automatische Aussteuerung, sofern das
  Gerät die Effekte anbietet
- **Rückkopplungsschutz**: Ohne verbundenes Bluetooth-Gerät startet die App nicht (abschaltbar),
  und beim Trennen der Verbindung stoppt sie automatisch, statt auf den Telefonlautsprecher
  zurückzufallen

## Bauen

Voraussetzungen: JDK 17+, Android SDK mit Platform 35.

```bash
cd android-mic-live
echo "sdk.dir=/pfad/zum/android-sdk" > local.properties
./gradlew assembleDebug
```

Das APK liegt danach unter `app/build/outputs/apk/debug/app-debug.apk`. Installation z. B. mit
`adb install -r app/build/outputs/apk/debug/app-debug.apk`.

Alternativ das Verzeichnis `android-mic-live` direkt in Android Studio öffnen.

## Benutzung

1. Bluetooth-Lautsprecher in den Android-Einstellungen koppeln und verbinden.
2. App öffnen, Mikrofon- und Benachrichtigungsberechtigung erteilen.
3. Gewünschtes Ausgabegerät wählen (oder auf „Automatisch“ lassen).
4. **Übertragung starten** – ab jetzt geht alles vom Mikrofon direkt auf die Box.
5. Verstärkung so weit aufdrehen, wie es nötig ist. Bei Pfeifen: leiser, mehr Abstand zur Box
   oder Echounterdrückung einschalten.

## Technische Hinweise

- `minSdk 26`, `targetSdk 35`, Kotlin + Jetpack Compose (Material 3)
- Audio-Kette: `AudioRecord` → Gain/Mute/Pegelmessung → `AudioTrack`, alles auf einem
  dedizierten Thread mit `THREAD_PRIORITY_URGENT_AUDIO`, 16 Bit PCM Mono
- Abtastrate wird geräteabhängig gewählt (48/44,1/32/16 kHz im A2DP-Modus, 16/8 kHz im SCO-Modus)
- Der Dienst läuft als `foregroundServiceType="microphone"`; Android zeigt dauerhaft den
  Mikrofon-Indikator an – das ist so gewollt und lässt sich nicht unterdrücken
- Änderungen an Gain und Stummschaltung wirken sofort, alle anderen Einstellungen öffnen die
  Audio-Streams im Hintergrund neu

### Warum ist es nicht latenzfrei?

Bluetooth-A2DP puffert und codiert (SBC/AAC/aptX). Die Verzögerung entsteht im
Bluetooth-Stack und im Lautsprecher, nicht in dieser App – kleinere Puffer in der App
verschieben davon nur einen kleinen Teil. Für echtes Monitoring in Echtzeit ist Kabel oder
ein Headset im SCO-Modus die bessere Wahl.

### Rückkopplung

Mikrofon und Lautsprecher im selben Raum ergeben eine Rückkopplungsschleife. Hilft:
Abstand halten, das Handy hinter die Box halten (nicht davor), Verstärkung niedrig lassen und
die Echounterdrückung aktivieren.

## Struktur

```
app/src/main/java/io/github/aiagenttom/miclive/
├── MainActivity.kt              # Compose-Einstieg, Berechtigungen, Gerätelist
├── MicLiveApp.kt                # Application, Notification-Channel
├── audio/
│   ├── AudioEngine.kt           # Aufnahme-/Wiedergabeschleife, Routing, Effekte
│   ├── LoopbackSettings.kt      # Einstellungsmodell + SharedPreferences-Store
│   ├── LoopbackState.kt         # Beobachtbarer Zustand für die UI
│   └── OutputDevices.kt         # Auflisten und Benennen der Audioausgänge
├── service/AudioLoopbackService.kt  # Vordergrund-Dienst
└── ui/                          # Compose-Oberfläche und Theme
```
