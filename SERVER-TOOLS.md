# Serverwerkzeuge und Koda AI testen

In v0.149beta öffnest du die Serverwerkzeuge über **…** rechts oben im Server-Dashboard. **Koda AI** ist der erste Menüpunkt und verwendet den Kontext dieses Servers. Zum Ausprobieren reichen bei vielen Funktionen die Vorschau oder eine lokale Testkopie.

## Hauptmenü, Support und Spenden testen

Für diese Schritte muss kein Server laufen. Du kannst alle Formulare schließen, ohne etwas abzusenden.

1. Tippe auf der Startseite auf **…**. Im Standarddesign stehen im Menü **Mehr** sieben Einträge mit Symbolen. Im Website-Design öffnet sich die eigene Symbolleiste.
2. Tippe auf **Support**. Das Menü enthält **Meine Tickets** und **Neues Ticket erstellen**.
3. Unter **Meine Tickets** steht ein offenes persönliches Gespräch oben. Wenn du abgemeldet bist, öffnet sich ein bestehendes persönliches Gespräch auf diesem Gerät direkt. Andernfalls erscheint die Anmeldung. Durch das Öffnen entsteht kein Ticket.
4. Über **Neues Ticket erstellen** gelangst du zur Auswahl zwischen **Bug melden**, **Server melden**, **Frage** und **Idee**. Wähle eine Art. Nach der Anmeldung kannst du das Formular ausfüllen. Erst beim Absenden entsteht ein Ticket.
5. Tippe auf **… → Spenden**. Lies die Erklärung und wähle **Abbrechen**. Du bleibst in der App. Erst **Ko-fi öffnen** führt zur externen Seite.

## Schnelltest in zwei Minuten

1. Öffne einen Server und tippe auf **…**. Jeder Menüpunkt hat ein eigenes Symbol. Das Menü zeigt nur die Werkzeuge, die zum Servertyp, zur Verbindung und zum aktuellen Status passen.
2. Tippe auf **?**. Die Erklärungen erscheinen direkt unter den Einträgen. Ziehe von der Mitte einer Zeile nach oben. Der Titel bleibt stehen. Der letzte Menüpunkt sollte vollständig über der Navigationsleiste zu sehen sein.
3. Schalte die Hilfe mit **×** neben dem Titel aus. Bei einer kurzen Liste, die vollständig ins Fenster passt, gibt es keinen unnötigen Scrollbereich. Tippe neben das Menü, um es zu schließen.
4. Öffne **… → Koda AI → Chats → Neuer Chat**. Sende vier kurze Testfragen ohne private Daten. Auch nach der vierten Antwort bleibst du im selben Chat. Ein Support-Ticket entsteht erst nach einer separaten Bestätigung.
5. Kehre auf den Serverbildschirm zurück und öffne die KI erneut. Unter **Chats** kannst du den Verlauf wieder aufrufen. Schalte für den Offline-Test die Verbindung nur dann aus, wenn keine laufenden Dienste sie brauchen. Der Verlauf lässt sich weiterhin lesen und löschen.

## Lokale Testserver

1. Öffne auf der Startseite **… → Testserver**. Oben stehen bereits angelegte Testserver. Wähle zum Kopieren eine gestoppte Java-Instanz aus. Du kannst aktuelle Dateien oder eine passende Sicherung als Quelle wählen.
2. Vergib einen eigenen Namen. Mit **Vorhandene Welten kopieren** bleiben Mods und Plugins aktiviert. Schalte die Weltkopie aus, wenn du eine frische Welt oder einen Start ohne zusätzliche Mods und Plugins testen möchtest. Die Kopie braucht eine eigene Spielinstallation. Koda-Tunnel und Zugangsdaten werden ausgelassen. Erweiterungen können eigene Netzwerkverbindungen aufbauen.
3. Öffne die Kopie und wähle **Einstellungen → Testoptionen**. Wähle zum Testen fünf Minuten und speichere. Der Timer zählt ab „Online“. Der Dienst prüft alle zehn Sekunden, ob die Zeit abgelaufen ist, und fordert dann einen regulären Stopp an. Du kannst den Timer bei gestopptem Server wieder ausschalten.
4. Überprüfe nach einem Start der Testkopie in `server.properties` die Werte von `enable-command-block`, `spawn-protection` und `spawn-monsters`. Einzelne Versionen und Modpacks können diese Eigenschaften ignorieren. Die Bindung bleibt auf `127.0.0.1`.

## MOTD bearbeiten

Öffne **MOTD bearbeiten** im Einrichtungsassistenten oder unter **Einstellungen → Zum Bereich springen → Welt und Spielregeln**. Markiere ein Wort und wähle eine Farbe oder einen Stil. Für einen Verlauf gib zwei sechsstellige Hex-Farben an. Ohne Auswahl wirkt der Verlauf auf die ganze Nachricht. Die Vorschau zeigt bei älteren Servern die nächstgelegenen Standardfarben.

Teste **Rückgängig**, **Wiederholen** und **Abbrechen**. Abbrechen verwirft den Entwurf. **Als Vorlage speichern** merkt sich separat eine eigene Vorlage auf dem Gerät. Mit **Anwenden** übernimmst du den Text. Bei einem bestehenden Server prüfst du die Anzeige nach dem nächsten regulären Start in der Serverliste. Die App warnt bei mehr als zwei Zeilen. Wie viel Text sichtbar ist, hängt auch von der Breite und Schrift des Clients ab.

## Spieler und Inventar

Unter **… → Gespeicherte Spielerstatistik** findest du auch importierte Dateien, deren Spieler der App bisher unbekannt waren. Fehlt der Name, erscheint die UUID. Der farbige Ersatzkopf bleibt sichtbar, bis ein Skin aus dem Cache oder vom Profildienst verfügbar ist. Tippe auf den Eintrag, um den gespeicherten Stand zu sehen. Prüfe Rüstung, Nebenhand, Schnellleiste und eine befüllte Endertruhe. Ein Tipp auf ein Item zeigt seine ID, Anzahl und gegebenenfalls Abnutzung.

Zum Testen sollte ein Spieler einen Block abbauen und sich einmal abmelden. Die Anzeige liest die zuletzt geschriebenen Dateien. Fehlt ein aktueller Spielstand, kann die App die letzte lesbare Sicherung anzeigen und kennzeichnet das. Eigene Symbole und Kürzel ersetzen nicht verfügbare Texturen. Ein Strich steht für einen fehlenden Messwert. Die genaue Spielzeit kommt aus den gespeicherten Ticks oder einer aktuellen KodaTransfer-Version.

## Die Einträge im Drei-Punkte-Menü

| Werkzeug | So probierst du es aus | Daran erkennst du das Ergebnis |
| --- | --- | --- |
| Leistungsverlauf | Lass einen Testserver mindestens 30 Sekunden laufen. Tippe auf TPS oder RAM, ziehe über das Diagramm und wechsle zwischen 30 Minuten und zwei Stunden. | Uhrzeit und Werte folgen dem Finger. Grün zeigt TPS, Orange den RAM in MB, Blau die Spielerzahl. Ein Strich steht für einen fehlenden Messwert. Die längere Ansicht enthält nur die bisher gesammelten Daten. |
| Beitrittsanfragen | Aktiviere die Whitelist auf einem Testserver. Lass einen Spieler außerhalb der Liste beitreten. Wähle **Ablehnen**, wenn du keinen Zugriff vergeben willst. | Die Anfrage erscheint bis zu zehn Minuten. Ablehnen entfernt sie. Freigeben trägt den Spieler in die Whitelist ein. Danach kann er erneut beitreten. |
| Speicherplatz | Vergleiche die Größen von Welten, Mods, Plugins und Sicherungen. Öffne den Papierkorb, falls vorhanden. Sieh dir die Bereinigung an und brich vor der Bestätigung ab. | Die Balken zeigen die Anteile am Gesamtverbrauch. Die Bereinigung erscheint nur bei passenden Logs oder Absturzberichten, die älter als 14 Tage sind. Der Papierkorb wird separat verwaltet. |
| Seit dem letzten erfolgreichen Start | Starte eine Testkopie vollständig, stoppe sie, ändere die RAM-Zuweisung und öffne den Vergleich vor dem nächsten Start. Stelle den alten Wert danach wieder ein. | Die alte und die neue Zuweisung erscheinen im Vergleich. Bei geänderten Konfigurationsdateien wird der Dateiname angezeigt. Der nächste erfolgreiche Start erneuert die Vergleichsbasis. |
| Lokalen Testserver erstellen | Stoppe die Quelle. Wähle aktuelle Dateien oder eine Sicherung und vergib einen eigenen Namen. Plane Platz für eine weitere Kopie der Welten ein. | Die Kopie steht als eigener Server mit lokaler Adresse und eigenem Port in der Liste. Koda-Tunnel, Zugangsdaten und Zeitpläne werden nicht übernommen. Mods können weiterhin eigene Netzwerkverbindungen aufbauen. |
| Als gehosteten Server duplizieren | Stoppe die Quelle und öffne bei bestehender Internetverbindung den Assistenten. Zum reinen Test verlasse ihn vor dem Erstellen. | Der Assistent übernimmt Servertyp und Version. Erst das Erstellen erzeugt eine eigenständige Kopie mit neuer Adresse und Port. |
| Gespeicherte Spielerstatistik | Lass einen Testspieler einen Block abbauen und sich abmelden. Warte, bis die Welt gespeichert wurde. | Bei vorhandenen Statistikdateien erscheinen unter anderem Spielzeit, abgebaute Blöcke und Tode. Der Spieler kann dabei offline sein. |
| Server-Icon zeichnen | Wähle eine Farbe, zeichne eine Linie und tippe auf **Rückgängig**. Schließe das Menü zum Testen ohne zu speichern. | Die Linie verschwindet. Speichern skaliert das Raster von 16 × 16 auf 64 × 64 Pixel und ersetzt das Serverbild. |
| QR-Code teilen | Öffne die Vorschau auf einem gehosteten Server bei aktiver Internetverbindung. Scanne den Code mit einem zweiten Gerät. | Der Java-Code enthält die angezeigte Adresse. Bei eingerichtetem Bedrock-Zugang enthält der zweite Code zusätzlich Name und Port für Minecraft. Du kannst die Vorschau ohne Versand schließen. |
| Schnellzugriff → Verknüpfung zum Startbildschirm | Bestätige das Anheften in einem unterstützten Launcher. Tippe auf die Verknüpfung eines gestoppten Servers. | Das richtige Dashboard öffnet sich. Der Server bleibt gestoppt. |
| 60-Sekunden-Profil mit spark | Öffne die Bestätigung auf einem laufenden Paper-Server. Brich zum Testen ohne Upload ab. Für ein echtes Profil muss spark installiert sein. | Nach dem bestätigten Start lädt spark das Profil zum Viewer hoch. Nach etwa einer Minute erscheint der Link in der Konsole. |

## Simple Voice Chat

Öffne **Einstellungen → Netzwerk & Automatisierung → Simple Voice Chat** auf einem unterstützten gehosteten Testserver. Aktiviere die Funktion und prüfe den zugewiesenen UDP-Port. Lass das Relay-Feld für die automatische Einrichtung leer. Starte den Testserver neu und prüfe mit zwei Spielern und passender Client-Mod, ob sich beide hören. Ein fehlgeschlagener Abruf des Ports muss den Schalter zurücksetzen.

## Chats, Tickets und Anhänge

- Öffne eine Frage und vergleiche sie mit einem Fehlerbericht. Nur beim Fehlerbericht solltest du eine zunächst leere Checkbox mit der Diagnosevorschau sehen. Für diesen Vergleich musst du kein Ticket absenden.
- Öffne in einem Testticket die Büroklammer. **Galerie** öffnet die Android-Auswahl für Fotos und Videos. **Datei** öffnet die Dokumentauswahl. Beide lassen sich abbrechen. Bei einem Serverlog solltest du vor dem Senden prüfen, ob der Inhalt vertrauliche Daten enthält.

**Chats** zeigt Aktionen und frühere Unterhaltungen. Der Verlauf liegt auf dem Gerät. Beim Senden verarbeitet OpenRouter die Frage und den aktuellen Kontext. Prüfe eingefügte Logs auf vertrauliche Angaben.

- Öffne **Menschlicher Support** und brich die Bestätigung ab. Es sollte kein neues Ticket erscheinen. **An Support senden** übergibt eine Kopie. Weitere KI-Nachrichten bleiben in der Unterhaltung.
- **Chat löschen** entfernt den lokalen Verlauf. Halte in der Ticketliste ein eigenes, unbeantwortetes KI-Ticket gedrückt, wenn du auch dieses zurückziehen möchtest. Tickets mit Antworten bleiben geschützt.
- Bearbeiten und Einmalanhänge solltest du nur in einem vereinbarten Testticket prüfen. Halte eine eigene Textnachricht gedrückt, ändere sie und öffne das Ticket erneut. Der aktualisierte Text sollte auf beiden Seiten zu sehen sein.
- Für Einmalanhänge braucht die Support-Seite die aktualisierte Admin-App. Der erste Abruf verbraucht den Schlüssel. Bei einem abgebrochenen Download nach dem Abruf muss der Anhang erneut gesendet werden.

## Start, Absturz und Schnellzugriff

- **Startfortschritt** zeigt die erreichte Phase. Die Restzeit nutzt bis zu fünf erfolgreiche Starts. Zum Abbruchtest drücke während des Starts einer Testkopie **Stopp**. Nach Abschluss eines eventuell noch laufenden Downloads muss sie gestoppt bleiben.
- **Jetzt neu starten** steht nach einem Absturz oberhalb des Logs und im Dashboard. Der Knopf durchläuft die normalen Startprüfungen. Du kannst die Einstellung prüfen, ohne einen Absturz auszulösen. Öffne **Server → Einstellungen → Nach Absturz automatisch neu starten**, schalte ein, öffne die Einstellungen erneut und schalte wieder aus.
- Die Automatik ist pro Server standardmäßig aus. Sie wartet bei geeigneten Abstürzen 30 Sekunden und versucht es höchstens fünfmal pro Stunde. Ein manueller Start oder das Ausschalten der Option verwirft den anstehenden Versuch. Wenn Android die ganze App beendet, endet auch der Timer.
- Über **… → Schnellzugriff → Verknüpfung zum Startbildschirm** kannst du ein Dashboard öffnen, ohne den Server zu starten. Unter **Zum App-Symbol hinzufügen** legst du das Dashboard im Menü des App-Symbols ab. Halte anschließend das App-Symbol gedrückt. Die **Kachel im Kontrollzentrum** führt zur Serverliste.
- Die Unterstützung für das Anheften hängt vom [Android-Launcher](https://developer.android.com/reference/android/appwidget/AppWidgetManager#requestPinAppWidget(android.content.ComponentName,android.os.Bundle,android.app.PendingIntent)) ab. Die [Xiaomi-Widget-Galerie](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1591) zeigt erst von Xiaomi freigegebene Widgets an.
- **KodaDash** zeigt Beitrittsanfragen unter den Spielern und den Verlauf in der Leistungsansicht. Im Dateimanager kannst du bei unterstützten Browsern einen Ordner wählen. Prüfe Ziel und Anzahl der Dateien und brich ab, wenn du nichts hochladen möchtest.

## Server-Widget unter HyperOS CN

### Über die Widget-Liste hinzufügen

Halte eine freie Fläche auf dem Startbildschirm gedrückt. Tippe auf **Widgets → 全部应用 (Apps with widgets)**. Scrolle in der App-Liste ganz nach unten und öffne **Android widgets (安卓小部件)**. In dieser zweiten Liste findest du **KodaHosting**. Der Launcher sortiert die Einträge dort nicht durchgehend nach dem sichtbaren App-Namen. Das Vorschaubild verwendet Beispieldaten. Wähle beim Hinzufügen einen eigenen Server aus. Über die Doppelpfeile im Widget kannst du die Zuordnung nachträglich ändern.

Die erste Liste ist Teil von Xiaomis Widget-Center. Xiaomi beschreibt die getrennten Listen in der [Widget-FAQ](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1591). Die Berechtigung für Startbildschirm-Verknüpfungen betrifft das Anheften aus der App. Sie schaltet keinen Katalogeintrag frei.

### Direkt vom Server aus hinzufügen

1. Öffne ein Server-Dashboard und wähle **… → Schnellzugriff → Status-Widget hinzufügen**. Das Berechtigungsfenster erscheint auf Xiaomi, Redmi und Poco auch beim Anheften einer Verknüpfung.
2. Tippe auf **Berechtigungen öffnen**. Erlaube in HyperOS für KodaHosting unter **Weitere Berechtigungen** den Eintrag **Home screen shortcuts** (创建桌面快捷方式). Je nach Systemversion öffnet sich die App-Info. Alternativ findest du die Einstellung unter [Datenschutz → Weitere Berechtigungen](https://www.mi.com/uk/support/faq/details/KA-497759/). Kehre danach zum Fenster zurück. Wenn die Freigabe schon aktiv ist, überspringe diesen Schritt.
3. Tippe im Fenster auf **Status-Widget hinzufügen** und bestätige im Launcher. Wiederhole die Schritte für einen zweiten Server. Jedes Widget speichert seine eigene Auswahl. Tippe auf die beiden entgegengesetzten Pfeile, um nur dieses Widget neu zuzuordnen. Damit kannst du auch ältere Widgets korrigieren.
4. Tippe auf den Servernamen, um das Dashboard zu öffnen. Die farbige Taste startet oder stoppt den angezeigten Server. Teste sie mit einer lokalen Testkopie. Während des Zustandswechsels ist die Taste ausgeblendet. Wenn ein Server entfernt wurde, wähle über das Widget einen neuen Server aus.
5. Das große Widget zeigt Spielerzahl und Plätze, RAM-Nutzung sowie TPS. Die drei Kurven zeigen die letzten fünf Minuten des aktuellen Laufs. Die App übernimmt die Messpunkte des Dienstes ungefähr alle zehn Sekunden. Fehlende Werte erscheinen als Strich. Für TPS braucht der Server eine Messquelle wie KodaDash. Bei geringer Widget-Höhe entfallen zuerst die Diagramme und dann die Messwerte. Auf schmalen Widgets wechselt die Taste zu einem Start- oder Stoppsymbol.

## Wenn etwas fehlt

Prüfe zuerst Servertyp, lokalen Testmodus, Internetverbindung und Serverstatus. Ein leerer Leistungsverlauf füllt sich während des Betriebs im Abstand von etwa zehn Sekunden. Ein lokaler Testserver hat keine öffentliche QR-Einladung. Der spark-Eintrag erscheint nur auf laufenden Paper-Servern. Fehlt die Verknüpfung, unterstützt der Launcher das Anheften möglicherweise nicht.
