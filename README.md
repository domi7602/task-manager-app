# CoreTask – Android-Systemmonitor und Task-Manager

CoreTask zeigt Systeminformationen, Prozesse, Apps und Dienste auf Android an. Die Oberfläche orientiert sich an einem Desktop-Task-Manager und verwendet Kotlin, Jetpack Compose und Material 3. Das Projekt besitzt einen eigenen ADB-Kern und benötigt weder Rust noch Shizuku.

## Funktionen

- Live-Dashboard mit Systemtelemetrie und Verlaufswerten.
- Prozessübersicht mit Suche, Sortierung und Details.
- Verwaltung von Apps, Hintergrundbeschränkungen und Komponenten.
- Übersicht über Dienste und Autostart-Apps.
- ADB-Verbindungsaufbau, Wireless-Debugging-Pairing und Shell-Ansicht.

## Zwei Betriebsarten

| Modus | Umfang |
| --- | --- |
| Basis | Lokal zugängliche System- und App-Informationen; zusätzliche Nutzungsstatistiken nach entsprechender Freigabe |
| ADB | Erweiterte Telemetrie und Verwaltungsaktionen über eine autorisierte ADB-Verbindung |

Der verfügbare Funktionsumfang hängt von Android-Version, Hersteller, Freigaben und ADB-Verbindung ab. ADB ist kein Root-Zugriff. Wireless Debugging ist regulär ab Android 11 verfügbar.

## Voraussetzungen

- Android 8.0 (API 26) oder neuer, für Wireless Debugging Android 11 oder neuer.
- Android SDK 35 und JDK 17.
- Android Studio oder Gradle Wrapper; optional ADB zur Installation.

Unter Arch/CachyOS:

```bash
sudo pacman -S --needed jdk17-openjdk android-tools
```

`android-tools` liefert `adb`; das Android SDK kommt über Android Studio oder
das AUR-Paket `android-sdk`.

## Bauen und installieren

Unter Linux im Repository-Stammordner:

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Unter Windows:

```powershell
.\build-apk.ps1
.\build-apk.ps1 -Install
```

Mit `-Release` erstellt das Skript eine unsignierte Release-APK, die vor der Installation signiert werden muss. Der Gradle-Stand ist Version 2.0.0 (Paket `com.coretask.monitor`).

## Sicherheit

Aktiviere Wireless Debugging nur bei Bedarf und bestätige Pairing-Anfragen ausschließlich für eigene beziehungsweise autorisierte Geräte. Ein ADB-Zugang kann Apps stoppen, Komponenten deaktivieren und weitere Systemaktionen durchführen. Deaktiviere keine unbekannten Systemkomponenten; dies kann wichtige Android-Funktionen beeinträchtigen. Beende die ADB-Verbindung nach Gebrauch.

## Projektstruktur

| Pfad | Aufgabe |
| --- | --- |
| [app/src/main/java/com/coretask/monitor/adb/](app/src/main/java/com/coretask/monitor/adb/) | ADB-Verbindung und Pairing |
| [app/src/main/java/com/coretask/monitor/data/](app/src/main/java/com/coretask/monitor/data/) | Lokale und Shell-basierte Telemetrie, Datenmodelle |
| [app/src/main/java/com/coretask/monitor/ui/](app/src/main/java/com/coretask/monitor/ui/) | Compose-Oberfläche |
| [CoreTaskViewModel.kt](app/src/main/java/com/coretask/monitor/CoreTaskViewModel.kt) | UI-Zustand, Aktualisierung und Verwaltungsaktionen |
| [app/build.gradle.kts](app/build.gradle.kts) | Build-Konfiguration und Abhängigkeiten |

## Tests

`./gradlew testDebugUnitTest` startet die Gradle-Unit-Tests. Prüfe zusätzlich auf einem Testgerät den Basis-Modus ohne ADB, Verbindungsabbrüche, erneutes Pairing und die Anzeige bei fehlenden Berechtigungen. Verwaltungsaktionen nur an entbehrlichen Test-Apps überprüfen.

## Lizenz

Eine separate Lizenzdatei liegt derzeit nicht im Repository. Öffentliche Sichtbarkeit allein gewährt keine allgemeine Nutzungserlaubnis.
