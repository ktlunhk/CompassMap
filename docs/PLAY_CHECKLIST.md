# Google Play publishing checklist — Compass Map

Project state after v1.29 (versionCode 30; v1.17 runs on the
Samsung A37, confirmed 2026-12-21): targets API 36 (Android 16),
original PNG icon, privacy policy / listing texts / declarations
drafted in docs/. **No signed AAB exists yet** and `bundleRelease`
is **unverified** until the first GitHub Actions run — the workflow
is not in the repo yet (see step 3). What remains is mostly account
steps only you can do.

## 1. Developer account (you)
- [ ] Create a Google Play Console account (one-time US$25) at
      play.google.com/console — personal account is fine.
- [ ] Complete identity verification (government ID) and, for
      personal accounts, Android device verification in the Play
      Console app.
- [ ] Note: a new personal account cannot publish publicly until it
      has run a **closed test with at least 12 testers opted in for
      14 continuous days**, then applied for production access.
      Start recruiting testers early — this is the slowest step.

## 2. Upload key and signing (you, one time)
Play App Signing keeps the real signing key at Google; you sign
uploads with your own upload key.
- [ ] Generate an upload keystore. Easiest without a computer: ask
      Muse to generate it and hand you the file + passwords to store
      safely, or use Android Studio's "Generate Signed Bundle" wizard
      on any computer. Command-line equivalent:
      keytool -genkeypair -v -keystore upload-keystore.jks \
        -alias upload -keyalg RSA -keysize 2048 -validity 10000
- [ ] Back up the keystore file and passwords somewhere safe (losing
      the upload key is recoverable via Play support, but slow).
- [ ] In GitHub repo ktlunhk/CompassMap: Settings → Secrets and
      variables → Actions → add secrets:
      COMPASSMAP_KEYSTORE_BASE64 (base64 of the .jks file),
      COMPASSMAP_KEYSTORE_PASSWORD, COMPASSMAP_KEY_ALIAS,
      COMPASSMAP_KEY_PASSWORD.
      Never commit the keystore or passwords to the repo.

## 3. Build the AAB (automatic)
- [ ] One-time: the workflow file `.github/workflows/build-aab.yml`
      is in the v1.29 zip but could not be committed by Muse (the
      GitHub App lacks workflow permission). Add it once via
      GitHub's website (Add file > Create new file, paste the
      contents) or ask Muse to upload it in the browser. Same
      zip-only gap for the binaries `docs/play-icon-512.png` and
      `docs/play-feature-graphic-1024x500.png` (canonical name).
- [ ] Every push to main runs .github/workflows/build-aab.yml.
      Open the repo's Actions tab, open the finished run, download
      the "compassmap-aab" artifact — that .aab is what Play accepts.
      (Without the secrets above it is unsigned and Play rejects it.)
- [ ] Bump versionCode/versionName in app/build.gradle for every
      upload; Play never accepts the same versionCode twice.

## 4. Store listing (you, texts prepared)
- [ ] Create the app in Play Console (name from docs/STORE_LISTING.md).
- [ ] Paste short/full description from docs/STORE_LISTING.md.
- [ ] Upload docs/play-icon-512.png as the store icon.
- [ ] Upload the feature graphic docs/play-feature-graphic-1024x500.png
      as 1024×500 (prepared 2026-12-21, binary so zip-only until
      uploaded via GitHub's website; awaiting your approval of the
      look).
- [ ] Take 4 phone screenshots and upload them (still needed;
      4+ at 1080px+ unlocks Play promotional placements):
      map + compass, Guide me there, Spots list, big Aa labels.
      Shoot at a public place with generic spot names.
- [x] Privacy policy page prepared and committed 2026-12-26 as
      docs/privacy.html (contact ktlunhk@gmail.com; markdown version
      docs/PRIVACY_POLICY.md updated to match). Committed is not
      live: Pages is not enabled yet and the URL below still 404s.
- [ ] Enable GitHub Pages (Settings > Pages > Deploy from a branch
      > main / /docs), check
      https://ktlunhk.github.io/CompassMap/privacy.html loads, then
      paste it into the listing. Required because the app uses
      location. (The in-app About screen also covers privacy.)

## 5. Declarations (answers prepared)
- [ ] Data safety, content rating, ads (none), target audience,
      app access: use docs/PLAY_DECLARATIONS.md.

## 6. Closed test, then production (you + testers)
- [ ] Create a closed testing release, upload the signed .aab,
      add at least 12 testers (email list or Google Group), send
      them the opt-in link.
- [ ] Keep 12+ testers opted in for 14 continuous days; collect
      feedback and fix issues (each fix = new versionCode + new AAB).
- [ ] Apply for production access in Play Console, answer the
      questions about your test, then create the production release.
- [ ] Google review of a first app can take days to a couple of
      weeks. Fix anything flagged and resubmit.

## Notes
- AIDE: the modernised Gradle build (AGP 8.13, compileSdk 36) will
  not build in old AIDE the way the v1.14 project did. Keep v1.14
  for on-phone AIDE builds if you still want them; the Java source
  itself is unchanged in style (plain Java, no AndroidX, no
  lambdas), and GitHub Actions is now the release build path.
- The debug APK Muse can build for smoke-testing is not the Play
  upload; only the signed .aab from Actions goes to Play.
