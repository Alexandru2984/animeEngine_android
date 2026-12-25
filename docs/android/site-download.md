# The download page on the website

Text for animaengine.eu's Android section, in English and Romanian, to
offer the preview APK before the app is on Google Play. The site lives in
its own repository; this page only holds the words. The site offered
0.1.0-alpha.1 from 20 December 2026, 0.1.0-alpha.2 from 21 December and
0.1.0-alpha.3 from 25 December;
its README says how it takes up a new version.

Before publishing it:

1. Make the APK with `scripts/android-site-apk.sh`
   ([release.md](release.md#the-apk-for-the-website)), from the tagged
   commit. It prints the two SHA-256 values below.
2. Fill in the parts in angle brackets: the version, the size, the two
   SHA-256 values and the links.
3. Choose the sentence about Google Play by how the key was given to it
   ([release.md](release.md#your-key-for-the-website-and-for-google-play)):
   **A** if Google Play signs with your key, **B** if Google made its own.
   Until the first upload, keep **A** only if you mean to give Google your
   key.
4. Add the part about the closed test once it exists in Play Console, with
   its link to join.

Downloads from the website do not count towards the closed test's 12
testers. Only people who join the test through Google Play do.

## English

### animaEngine for Android: preview

animaEngine for Android is a preview. It is not on Google Play yet. It
works, but it may have bugs, and things may change from one version to
the next. Try it if you are happy with that, and tell us what goes wrong.

**[Download animaEngine <version> for Android](<link>)** (APK, <size> MB)

- SHA-256 of the file: `<sha256>`
- SHA-256 of the signing certificate: `<certificate sha256>`

**Before you install**

- You need Android 8.0 or later, on a 64-bit phone, as almost every phone
  of recent years is.
- Your phone asks you to let your browser or file manager install apps.
  Allow it for this install. You can turn it off again afterwards.
- Android or Google Play Protect may warn you that the app does not come
  from Google Play.
- Floating characters need a phone whose graphics draw with Vulkan. On
  other phones the app says so and they stay off. The app and the live
  wallpaper work on every phone.

**Good to know**

- There are no automatic updates. The app has no access to the internet
  at all, so it cannot look for new versions: come back to this page. A
  new version installs over the old one and keeps your scenes.
- Uninstalling deletes your scenes. Before you uninstall, save them with
  **Settings → Back up**.
- **A:** When animaEngine comes to Google Play, you can install it from
  there over this version, and your scenes stay.
- **B:** To move to the Google Play version later: save your scenes with
  **Settings → Back up**, uninstall this version, install the one from
  Google Play, then use **Settings → Restore**.
- The app collects nothing and sends nothing:
  [privacy policy](<privacy policy link>).

**Something wrong?** In the app, open **Settings → Diagnostics** and tap
**Copy**. Paste it into a
[new issue on GitHub](https://github.com/Alexandru2984/animeEngine_android/issues/new),
with what you did and what happened. The diagnostics give the app's
version, the phone, its Android version, graphics and screen, the
language, the number of characters in the scene, and the app's last
errors. Read them before you send them: an error may name one of your
files.

**Help bring it to Google Play.** Google lets a new developer publish only
after 12 people have tested the app for 14 days in a row. If you have an
Android phone and a Google account, [join the test](<closed test link>)
and keep the app for at least 14 days. You then get it, and its updates,
from Google Play.

## Română

### animaEngine pentru Android: versiune de probă

animaEngine pentru Android este o versiune de probă. Nu e încă pe Google
Play. Funcționează, dar poate avea erori, iar unele lucruri se pot schimba
de la o versiune la alta. Încearc-o dacă ești de acord cu asta și spune-ne
ce nu merge.

**[Descarcă animaEngine <version> pentru Android](<link>)** (APK, <size> MB)

- SHA-256 al fișierului: `<sha256>`
- SHA-256 al certificatului de semnare: `<certificate sha256>`

**Înainte de instalare**

- Ai nevoie de Android 8.0 sau mai nou, pe un telefon pe 64 de biți, cum
  sunt aproape toate telefoanele din ultimii ani.
- Telefonul îți cere să permiți browserului sau managerului de fișiere să
  instaleze aplicații. Permite-i pentru această instalare. Poți opri
  permisiunea după aceea.
- Android sau Google Play Protect te poate avertiza că aplicația nu vine
  de pe Google Play.
- Personajele plutitoare au nevoie de un telefon a cărui grafică desenează
  cu Vulkan. Pe alte telefoane, aplicația îți spune asta și ele rămân
  oprite. Aplicația și fundalul animat merg pe orice telefon.

**Bine de știut**

- Nu există actualizări automate. Aplicația nu are deloc acces la
  internet, deci nu poate căuta versiuni noi: revino pe această pagină. O
  versiune nouă se instalează peste cea veche și îți păstrează scenele.
- Dezinstalarea îți șterge scenele. Înainte să dezinstalezi, salvează-le
  din **Setări → Copie de rezervă**.
- **A:** Când animaEngine va apărea pe Google Play, îl vei putea instala
  de acolo peste această versiune, iar scenele rămân.
- **B:** Ca să treci mai târziu la versiunea de pe Google Play: salvează-ți
  scenele din **Setări → Copie de rezervă**, dezinstalează această
  versiune, instaleaz-o pe cea de pe Google Play, apoi folosește
  **Setări → Restaurează**.
- Aplicația nu colectează nimic și nu trimite nimic:
  [politica de confidențialitate](<privacy policy link>).

**Ceva nu merge?** În aplicație, deschide **Setări → Diagnosticare** și
apasă **Copiază**. Lipește textul într-un
[issue nou pe GitHub](https://github.com/Alexandru2984/animeEngine_android/issues/new),
împreună cu ce ai făcut și ce s-a întâmplat. Diagnosticarea conține
versiunea aplicației, telefonul, versiunea de Android, grafica și ecranul,
limba, numărul de personaje din scenă și ultimele erori ale aplicației.
Citește-o înainte s-o trimiți: o eroare poate numi unul dintre fișierele
tale.

**Ajută-ne să ajungem pe Google Play.** Google lasă un dezvoltator nou să
publice o aplicație doar după ce 12 oameni au testat-o 14 zile la rând.
Dacă ai un telefon cu Android și un cont Google,
[intră în test](<closed test link>) și păstrează aplicația cel puțin 14
zile. Atunci o primești, cu actualizările ei, de pe Google Play.
