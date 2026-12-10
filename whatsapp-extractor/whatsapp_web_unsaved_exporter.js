/**
 * WhatsApp Web Kontakt-Extraktor (für ungespeicherte Nummern aus der eigenen Sitzung)
 *
 * Anwendung:
 * 1. Öffne https://web.whatsapp.com im Browser (Chromium/Brave/Firefox) und melde dich an.
 * 2. Scrolle einmal langsam durch deine Chat-Liste (oder öffne die Gruppeninfo einer Gruppe),
 *    damit WhatsApp Web die sichtbaren Einträge in den DOM lädt.
 * 3. Drücke F12 -> Tab "Konsole", füge dieses Skript ein und drücke Enter.
 * 4. Es wird automatisch eine fertige Datei "whatsapp_ungespeicherte_kontakte.vcf" heruntergeladen.
 * 5. Übertrage die .vcf auf dein Handy und importiere sie in ProfilKontaktSync -> ".vcf importieren".
 */
(() => {
  const found = new Map(); // normalizedPhone -> { phone, name }

  // Erkennt internationale Telefonnummern im typischen WhatsApp-Format (+49 ..., +41 ..., +43 ...)
  const phoneRegex = /\+\d{1,3}[\s\-]?\(?\d{2,5}\)?(?:[\s\-]?\d{2,5}){2,4}/g;

  const normalizeKey = (num) => num.replace(/[^\d+]/g, '');

  const scanElement = (root) => {
    const candidates = root.querySelectorAll('span[title], div[role="listitem"], div[data-testid]');
    candidates.forEach((el) => {
      const textSources = [el.getAttribute('title') || '', el.innerText || ''];
      for (const txt of textSources) {
        const matches = txt.match(phoneRegex);
        if (!matches) continue;
        for (const rawPhone of matches) {
          const cleanPhone = rawPhone.trim().replace(/\s+/g, ' ');
          const key = normalizeKey(cleanPhone);
          if (key.length < 9 || key.length > 17) continue;

          // Optionalen WhatsApp-Push-Namen ("~Max Mustermann") im selben Listenelement suchen
          let pushName = '';
          const container = el.closest('[role="listitem"]') || el.parentElement;
          if (container) {
            const tildeMatch = (container.innerText || '').match(/~\s*([^\n\r+]{2,45})/);
            if (tildeMatch && tildeMatch[1]) {
              pushName = tildeMatch[1].trim();
            }
          }

          const existing = found.get(key);
          if (!existing || (!existing.name && pushName)) {
            found.set(key, {
              phone: cleanPhone,
              name: pushName || `WhatsApp ${cleanPhone}`
            });
          }
        }
      }
    });
  };

  scanElement(document);

  if (found.size === 0) {
    alert(
      'Keine ungespeicherten Telefonnummern im sichtbaren Bereich gefunden.\n' +
      'Tipp: Scrolle kurz durch deine Chat-Liste oder öffne eine Gruppeninfo und führe das Skript erneut aus.'
    );
    return;
  }

  const lines = [];
  for (const { phone, name } of found.values()) {
    const safeName = name.replace(/[;,\n\r]/g, ' ').trim();
    lines.push('BEGIN:VCARD');
    lines.push('VERSION:3.0');
    lines.push(`FN:${safeName}`);
    lines.push(`N:;${safeName};;;`);
    lines.push(`TEL;TYPE=CELL:${phone}`);
    lines.push('NOTE:Exportiert aus WhatsApp Web (ungespeicherter Kontakt)');
    lines.push('END:VCARD');
  }

  const vcfBlob = new Blob([lines.join('\r\n') + '\r\n'], { type: 'text/vcard;charset=utf-8' });
  const url = URL.createObjectURL(vcfBlob);
  const a = document.createElement('a');
  a.href = url;
  a.download = 'whatsapp_ungespeicherte_kontakte.vcf';
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);

  console.log(`[WhatsApp Exporter] ${found.size} Nummern erfolgreich als .vcf heruntergeladen.`);
})();
