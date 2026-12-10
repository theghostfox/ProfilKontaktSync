# ProfilKontaktSync (GrapheneOS Privat ↔ Arbeitsprofil)

Eine schlanke, komplett lokale Android-App (Kotlin + Jetpack Compose) zum **duplikatfreien Synchronisieren von Kontakten** zwischen dem normalen Privatprofil und dem Arbeitsprofil (Managed Profile, z. B. via Shelter/Insular) unter GrapheneOS — ohne Cloud, ohne Google-Konto, ohne Drittanbieter-Server.

## Funktionen

1. **Cross-Profile-Sync (Empfohlen · 100 % Offline)**
   - Erzeugt ein UTF-8 vCard-Paket und teilt es über das Android Share-Sheet ans andere Profil (oben im Teilen-Menü einfach auf den Tab **Arbeit** bzw. **Privat** wechseln).
   - Benötigt **keine Netzwerk-Berechtigung** unter GrapheneOS und funktioniert zuverlässig auch auf Android 17+.
2. **Lokaler Loopback-Direktsync (`127.0.0.1`)**
   - Optionaler, PIN-geschützter Mini-Server, der strikt nur an `127.0.0.1` bindet (nie im WLAN/Internet).
   - Im Quellprofil auf **Bereitstellen** tippen, ins andere Profil wechseln, auf **Abrufen** tippen.
   - *(Hinweis: Benötigt die GrapheneOS-Netzwerk-Berechtigung; ab Android 17 kann Loopback zwischen Profilen systemseitig eingeschränkt sein — dann einfach Weg 1 nutzen.)*
3. **Intelligente Merge-Vorschau (Keine Duplikate, kein Löschen)**
   - Erkennt bestehende Kontakte zuverlässig per normalisierter Telefonnummer (`+49`/`0049`/`0`) oder Name.
   - Zeigt vor dem Schreiben genau an: **Neu**, **Ergänzen** (z. B. fehlende Zweitnummer/E-Mail) und **Identisch (übersprungen)**.
4. **vCard (`.vcf`) Import & Backup**
   - Importiert beliebige `.vcf`-Dateien (z. B. aus dem beiliegenden `whatsapp-extractor/whatsapp_web_unsaved_exporter.js`) duplikatfrei in das aktuelle Profil.

## Installation auf GrapheneOS

1. Lade die fertige `ProfilKontaktSync-v1.0.0.apk` aus den **GitHub Releases** herunter.
2. Installiere sie im **Privatprofil**.
3. Klone/installiere exakt dieselbe APK ins **Arbeitsprofil** (z. B. über Shelter/Insular → „In Arbeitsprofil klonen“).
4. Erteile in **beiden** Profilen den **vollen Kontaktzugriff** (nicht „Kontaktbereiche / Contact Scopes“, da Android sonst das Schreiben verweigert).
5. Für Weg 1 (Cross-Profile-Sync) darf die **Netzwerk-Berechtigung** in GrapheneOS komplett **ausgeschaltet** bleiben.

## Bonus: Ungespeicherte WhatsApp-Kontakte übernehmen

- **Fall A (Kontakte wurden in WhatsApp benannt, fehlen aber im Handy-Adressbuch):**
  WhatsApp → *Einstellungen → Datenschutz → Kontakte → WhatsApp-Kontakte* deaktivieren und die Option **„Kontakte auf Telefon speichern“** bestätigen. Danach erkennt `ProfilKontaktSync` sie automatisch.
- **Fall B (Nummern nur in Chats/Gruppen, nie gespeichert):**
  Nutze das Skript `whatsapp-extractor/whatsapp_web_unsaved_exporter.js` in WhatsApp Web, um eine `.vcf`-Datei zu erzeugen, und importiere sie über **`.vcf importieren`** in `ProfilKontaktSync`.
