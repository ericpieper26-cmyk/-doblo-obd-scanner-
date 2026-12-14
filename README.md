# Doblo OBD

Kostenlose, werbefreie Android-App zum **Auslesen und Löschen von OBD2-Fehlercodes** über einen
WLAN-ELM327-Adapter (getestet gegen den Simulator, Zielfahrzeug: Fiat Doblo 263, 1.3 Multijet, Bj. 2016,
Adapter: cartrend OBDII WiFi, Art.-Nr. 10559).

## Funktionen (v0.3)

| Bereich | Inhalt |
|---|---|
| Verbindung | WLAN-ELM327 per TCP (Standard `192.168.0.10:35000`), automatische Bindung ans Adapter-WLAN, Demo-Modus ohne Auto |
| Fehlercodes | Gespeichert (03), ausstehend (07), permanent (0A), deutsche Klartexte offline (~190 Codes + Gruppen-Fallback) |
| Fiat-Fehlerspeicher | Herstellerspeicher des Motorsteuergeräts per UDS (0x19) bzw. KWP2000 (0x18), über 7E0 oder Fiat-29-Bit-Adresse 18DA10F1 – zeigt u. a. Glühanlagen-/Notlauffehler, die generisches OBD2 nicht meldet |
| Diagnose-Log | Alle Befehle und Rohantworten des Adapters, teilbar zur Fehlersuche |
| Löschen | Mode 04 plus Fiat-Speicher (UDS 0x14 / KWP 0x14) mit Sicherheitsabfrage, Auswertung von Ablehnungen (z. B. Motor läuft → NRC 0x22) |
| Live-Daten | Drehzahl, Temperaturen, Ladedruck, Luftmasse, Raildruck, Spannung u. a. (nur vom Auto unterstützte PIDs) |
| Fahrzeug | FIN, Motorkontrollleuchte, Readiness-Monitore (AU), Bordspannung, Adapter-/Protokollinfo |
| Terminal | Freie AT-/OBD-Befehle |
| Bericht | Fehlerbericht als Text teilen (Mail, Messenger, Werkstatt) |

## Grenzen

- Standard-OBD2 erreicht beim Doblo das **Motorsteuergerät**. Airbag, Body Computer, ABS und Kombiinstrument
  nutzen Fiat-eigene Diagnose (teils B-CAN auf Pin 1/9). Das ist für eine spätere Version vorgesehen und hängt davon
  ab, ob der Adapter diese Pins beschaltet.
- Herstellerspezifische Fiat-Codes (P1xxx, B1xxx, U1xxx …) werden erkannt und als solche markiert, haben aber keinen Detailtext.

## Installation

1. Auf dem Handy [Releases → neueste Version](../../releases/latest) öffnen und die Datei `doblo-obd-<version>.apk` antippen.
2. APK aufs Handy kopieren, öffnen, „Installation aus unbekannten Quellen“ für den Dateimanager erlauben.

## Benutzung

1. Adapter einstecken, Zündung an.
2. Handy mit dem WLAN des Adapters verbinden, „Kein Internet – verbunden bleiben“ bestätigen.
3. App öffnen → **Verbinden**. Die Fehler werden direkt ausgelesen.
4. Löschen nur mit **Zündung an, Motor aus**.

## Aufbau

```
obd-core/   reines Kotlin/JVM: Transport (TCP, Simulator), ELM327, ISO-TP, OBD-Dienste, DTC-Datenbank – mit Unit-Tests
app/        Android (Jetpack Compose): ViewModel, WLAN-Bindung, Oberfläche
```

Bauen: `./gradlew :obd-core:test :app:assembleDebug` (benötigt Android SDK, JDK 17).
