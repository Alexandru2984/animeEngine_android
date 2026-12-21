# Google Play Console: what to fill in

The answers and texts for the Play Console forms, ready to paste. They
describe the app as it is built: no internet access, no data collected,
no ads. Change any text the app stops matching.
The requirements themselves are in [release.md](release.md#4-google-play).

## Store listing

Graphics Play asks for, still to make: the 512 × 512 icon, a
1024 × 500 feature graphic, and at least two phone screenshots. Take the
screenshots on your phone: the home screen with the scene, the editor, the
wallpaper, and the floating characters over another app.

**App name** (at most 30 characters): `animaEngine`

**Category:** Personalization.

**Short description** (at most 80 characters)

- English: `Animated characters on your wallpaper, over your apps and in the app.`
- Română: `Personaje animate pe fundal, peste aplicații și în aplicație.`

**Full description, English**

```text
animaEngine puts small animated characters on your phone. Arrange a scene, then keep it alive:

• As a live wallpaper, behind your home screen.
• As floating characters, in small windows over your other apps, until you pause or stop them from their notification.
• In the app, where you edit it.

Make the scene yours: move the characters, throw them, change their size, speed and how they move, and add your own pictures, GIFs or short MP4 videos. Save scenes and switch between them, export one to share it as a file, and back everything up in one file.

Private by design: the app has no internet access. It collects nothing, shows no ads and needs no account. Your scenes and pictures stay on your phone.

About the permissions:
• Display over other apps: only for the floating characters, and only if you allow it.
• Notifications: the floating characters keep one while they are shown, to pause or stop them.

In English and Romanian. Open source (MIT).
```

**Full description, Română**

```text
animaEngine aduce personaje animate mici pe telefonul tău. Aranjează o scenă și las-o să prindă viață:

• Ca fundal animat, în spatele ecranului de pornire.
• Ca personaje plutitoare, în ferestre mici peste celelalte aplicații, până le pui pe pauză sau le oprești din notificare.
• În aplicație, unde o editezi.

Fă scena a ta: mută personajele, aruncă-le, schimbă-le mărimea, viteza și felul în care se mișcă, și adaugă propriile imagini, GIF-uri sau videoclipuri MP4 scurte. Salvează scene și treci de la una la alta, exportă una ca s-o trimiți ca fișier și fă o copie de rezervă a tuturor într-un singur fișier.

Privată din construcție: aplicația nu are acces la internet. Nu colectează nimic, nu are reclame și nu cere cont. Scenele și imaginile tale rămân pe telefon.

Despre permisiuni:
• Afișare peste alte aplicații: doar pentru personajele plutitoare, și doar dacă o permiți.
• Notificări: personajele plutitoare păstrează una cât sunt afișate, ca să le poți pune pe pauză sau opri.

În română și engleză. Open source (MIT).
```

## App content

**Privacy policy.** [privacy-policy.md](privacy-policy.md), in English and
Romanian. The repository is public, so the file's page on GitHub can be
the URL:
`https://github.com/Alexandru2984/animeEngine_android/blob/main/docs/android/privacy-policy.md`.
A page of your own is better: the website has it since 20 December 2026,
at `https://animaengine.eu/privacy/#android`, and that address stays
yours if the repository moves.

**Contact details** (Store settings). Email: `support@animaengine.eu`,
the address the website and the privacy policy give. Website:
`https://animaengine.eu`. Google shows both on the store listing.

**Ads.** No.

**App access.** All functionality is available without special access: no
account, no login.

**Content rating.** In the questionnaire, the app has no violence, no
sexual content, no profanity, no drugs, no gambling and no purchases. It
has no chat and no way for its users to reach each other, shares no
location, and has no content from other users: pictures a person imports
stay on their phone. Sending a scene goes through Android's share sheet,
to an app the user picks; the app itself sends nothing anywhere. The rating that comes out should be the lowest (PEGI 3 /
Everyone), but the questionnaire decides.

**Target audience.** Your choice. Including ages under 13 brings in
Google's Families policy and a stricter review. The app may meet it (no
ads, no data), but 13 and over keeps the first review simpler.

**Data safety.**

- Does the app collect or share any of the required user data types?
  **No.**
- Then the form asks nothing about encryption or deletion. The section
  will say "No data collected" and "No data shared with third parties".
  A scene the user sends through the share sheet is a transfer they start
  themselves, to an app they pick, which Google's form does not count as
  sharing.

**Foreground service permissions.** The floating characters are the only
foreground service: type `specialUse`.

- What it does (paste):

  > The floating characters show the user's animated characters in small
  > windows above other apps, for as long as the user keeps them on. The
  > user starts them in the app, after allowing "Display over other
  > apps", or with the app's Quick Settings tile once added. A
  > notification stays while they are shown, with Pause and Stop. The
  > service runs only while the characters are shown.

- Why no other type fits: none of Android's types covers a visible overlay
  the user starts and stops.
- **The video Play asks for:** record the screen on the phone, under a
  minute.
  1. Open the app and tap **Floating characters**.
  2. Allow **Display over other apps**.
  3. Start them, go home, and open another app: the characters are on
     top.
  4. Pull down the notification, tap **Pause**, then **Stop**: they go.

  Upload it unlisted (YouTube, for example) and paste the link.

The first release keeps the floating characters (the owner's decision, 20
December 2026), however long the review takes. Only if Google refuses
`specialUse` could a release leave them out: the wallpaper and the app do
not need them.

## The closed test (new personal account)

Google's rule, from its help page: before applying for production, a
personal account made after 13 November 2023 runs a closed test. When you
apply, at least 12 testers must have been opted in for the 14 days
before, without a break. The application then asks about the test, the
app, and whether it is ready.

1. **Closed testing → Create track.** Upload the signed AAB
   ([release.md](release.md#3-signing)).
2. **Testers.** Add them as an email list, or as a Google Group, which
   lets people join themselves.
3. **Share the opt-in link.** Each tester opens it with the Google account
   their phone uses, taps **Become a tester**, and then installs the app
   from Google Play: the link alone is not enough.
4. **Keep 12 opted in for 14 days in a row.** Ask for a few more than 12:
   one who leaves the test early breaks the count. On the Console's
   dashboard you can see how many are opted in and for how long.
5. **Keep notes for the application.** Who tested, what they reported, and
   what you changed. The application asks how you found testers and what
   they said. A new build during the test is fine and shows the test was
   used.
6. **Apply for production** from the Dashboard.

Paid "12 testers" services exist. Strangers who opt in and never open the
app are what the application's questions are there to tell apart from a
real test, so the safest testers are people who will use the app and
tell you what broke.
