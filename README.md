# Doblo OBD

Kostenlose, werbefreie Android-App zum **Auslesen und Löschen von OBD2-Fehlercodes** über einen
WLAN-ELM327-Adapter (getestet gegen den Simulator, Zielfahrzeug: Fiat Doblo 263, 1.3 Multijet, Bj. 2016,
Adapter: cartrend OBDII WiFi, Art.-Nr. 10559).

## Funktionen (v0.5)

| Bereich | Inhalt |
|---|---|
| Verbindung | WLAN-ELM327 per TCP (Standard `192.168.0.10:35000`), automatische Bindung ans Adapter-WLAN, Demo-Modus ohne Auto |
| Fehlercodes | Gespeichert (03), ausstehend (07), permanent (0A), deutsche Klartexte offline (~190 Codes + Gruppen-Fallback) |
| Fiat-Fehlerspeicher | Scan aller Steuergeräte (Motor, Getriebe, ABS/ESP, Lenkung, Body Computer, Airbag, Kombiinstrument, Einparkhilfe, Radio) per UDS (0x19) bzw. KWP2000 (0x18) über Fiat-29-Bit-Adressen `18DA<xx>F1`, Motor auch über 7E0 – zeigt u. a. Glühanlagen-/Notlauffehler, die generisches OBD2 nicht meldet |
| Diagnose-Log | Alle Befehle und Rohantworten des Adapters, teilbar zur Fehlersuche |
| Löschen | Mode 04 plus Fiat-Speicher (UDS 0x14 / KWP 0x14) mit Sicherheitsabfrage, Auswertung von Ablehnungen (z. B. Motor läuft → NRC 0x22) |
| Live-Daten | Drehzahl, Temperaturen, Ladedruck, Luftmasse, Raildruck, Spannung u. a. (nur vom Auto unterstützte PIDs) |
| Fahrzeug | FIN, Motorkontrollleuchte, Readiness-Monitore (AU), Bordspannung, Adapter-/Protokollinfo |
| Terminal | Freie AT-/OBD-Befehle |
| Bericht | Fehlerbericht als Text teilen (Mail, Messenger, Werkstatt) |

## Grenzen

- Steuergeräte am Fiat-B-CAN (Pin 1/9, 50 kbit/s) sind mit einem einfachen ELM327 nur erreichbar, wenn der
  Body Computer sie über den OBD-CAN weiterleitet. Welche antworten, zeigt der Scan.
- Kein Codieren, Anlernen oder Flashen (herstellergeschützt, mit WLAN-ELM327 riskant).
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

## Signatur

Die APK wird mit dem festen Schlüssel `app/sideload.keystore` signiert, damit sich Updates über die
installierte Version installieren lassen. Der Schlüssel ist bewusst im Repo (private Nutzung, kein Play Store).
Wer das Repo öffentlich lässt, sollte wissen: Damit signierte APKs könnte jeder bauen.
