# MLFileManager

Gestore di file per Android delle **MLapps**, ispirato a File Manager+, in stile Material You con il tema condiviso [MLTheme](https://github.com/marco90-cyber/MLTheme).

## Cosa fa

- Home con spazio usato, memorie (anche micro SD e USB), categorie e server salvati
- Sfoglia, cerca, copia, sposta, rinomina, elimina (con cestino), condividi
- Visualizzatore foto, lettore video e musica, lettore PDF
- Editor di testo (e nuovo file di testo)
- Archivi: sfoglia come cartelle, comprimi in ZIP (anche con password), aggiungi/togli file; RAR, 7z e TAR in lettura
- Gestore app: elenco, spazio usato, salva/condividi l'APK, disinstalla
- Ricerca con filtri per tipo, dimensione e data
- **Accesso da rete**: server FTP e dal browser, per passare file al PC
- Analisi archiviazione: categorie, file grandi, download duplicati
- Server salvati: stato, modifica di nome, indirizzi, porta e password, prova del collegamento
- Dispositivi: ricerca in rete e collegamento FTP agli altri, anche fuori casa con Tailscale
- Server come la memoria del telefono: ricerca con filtri, copia/taglia/incolla (anche tra server), comprimi ed estrai, condividi, proprietà, nuovo file e modifica dei testi, foto da scorrere, video e musica in streaming

Il server per MLFoto (prima `MLFotoServer.apk`) ora è in [MlServer](https://github.com/marco90-cyber/MlServer).

## Orologi Wear OS

`MLFileManager-Wear.apk` è la versione per l'orologio: riceve file dal telefono e dal PC (l'app del telefono lo trova
da sola in Dispositivi, oppure si apre l'indirizzo nel browser), sfoglia la memoria e installa APK e quadranti.

Wear OS non ha una schermata per concedere questi due permessi: si danno una volta sola con ADB.

```
adb install MLFileManager-Wear.apk
adb shell appops set --uid com.marco90.mlfilemanager.wear MANAGE_EXTERNAL_STORAGE allow
adb shell appops set com.marco90.mlfilemanager.wear REQUEST_INSTALL_PACKAGES allow
```

Senza il primo l'app usa solo la propria cartella: ricevere e installare funziona lo stesso.

## Requisiti

Android 12 o successivo, con il permesso **Accesso a tutti i file**.

## APK

Ogni modifica su `main` viene compilata da GitHub Actions: l'APK si trova nella sezione **Releases**.

## Licenza

MLFileManager è software libero distribuito con licenza [GPL-3.0](LICENSE).

Parte dell'accesso da browser (`net/WebFiles.kt` e la pagina `assets/web.html`) deriva da
[Homedroid](https://github.com/sudiptacmd/homedroid) di Sudipta Goswami, GPL-3.0.
