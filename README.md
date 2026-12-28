# MLFileManager

Gestore di file per Android delle **MLapps**, ispirato a File Manager+, in stile Material You con il tema condiviso [MLTheme](https://github.com/marco90-cyber/MLTheme).

## Due app

Ogni Release contiene due APK. Hanno lo stesso identificativo: su un dispositivo se ne installa **una sola**.

### MLFileManager (`MLFileManager.apk`)

- Home con spazio usato, memorie (anche micro SD e USB), categorie e server salvati
- Sfoglia, cerca, copia, sposta, rinomina, elimina (con cestino), condividi
- Visualizzatore foto, lettore video e musica
- **Accesso da rete**: server FTP e dal browser, per passare file al PC
- Analisi archiviazione: categorie, file grandi, download duplicati
- Dispositivi: ricerca in rete e collegamento FTP agli altri, anche fuori casa con Tailscale

### MLFoto Server (`MLFotoServer.apk`, solo 64 bit)

- Server **FTP** e accesso dal **browser**, con galleria foto
- Riconosce cose e testo nelle foto ricevute (ML Kit, in locale): la galleria ha la ricerca e MLFoto ne usa i risultati
- Trasferimenti in corso, avvio automatico, Tailscale

## Requisiti

Android 12 o successivo, con il permesso **Accesso a tutti i file**.

## APK

Ogni modifica su `main` viene compilata da GitHub Actions: gli APK si trovano nella sezione **Releases**.

## Licenza

MLFileManager è software libero distribuito con licenza [GPL-3.0](LICENSE).

Parte dell'accesso da browser (`net/WebFiles.kt` e la pagina `assets/web.html`) deriva da
[Homedroid](https://github.com/sudiptacmd/homedroid) di Sudipta Goswami, GPL-3.0.
