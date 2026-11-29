# RayanPhonebook — دفتر تلفن رایان سیستم

Android app built with Kotlin, Jetpack Compose, Room, WorkManager and optional Firebase Authentication/Firestore.

## Included features

- Contact list and dedicated contact details page. Tapping a contact opens its details; the first actions are Call, SMS and Edit. Contacts with multiple numbers show a number chooser. Call/SMS are disabled when no number exists. More menu contains Edit, Delete and Favorites.
- Long-press multi-select, select all, bulk categories, bulk delete, bulk deletion of contacts without numbers, selected VCF export.
- Duplicate detection, merge duplicates, and selecting duplicate contacts for deletion.
- Contact search, categories, favorites, filters, VCF/Excel import and export.
- Password-protected AES-256-GCM backup. Choose Google Drive in Android's file picker to store/restore the encrypted backup.
- App lock with a local PIN and Android biometric prompt (fingerprint/biometric where available).
- Support/report screen: email, WhatsApp, Telegram and phone.
- Automatic daily local backup and optional periodic Firebase sync (15-minute WorkManager interval when network is available and the user is signed in).
- GitHub Actions workflow for debug APK; optional signed release APK when a persistent signing key is configured.
- Android version code increases with each GitHub Actions run.

## New in this version

- Modern contact page (Google Contacts style): header with photo/name/organisation, quick actions (Call, SMS, Edit, Share), per-number call/SMS buttons, long-press to copy, email action, details card, created/last-modified times. Delete and Favorite are in the More menu.
- Import preview for VCF/Excel/phone/backup: shows the contact count before confirming, with Select all, Deselect all, only-with-number, only-with-name, per-category selection and search.
- Duplicate manager: per group **Merge** (keeps photo, names, all numbers and other info) or **Delete duplicates** (keeps the most complete one). Manual merge of any selected contacts.
- Trash bin: deleted contacts are kept 30 days and can be restored or deleted permanently.
- Rename categories; sort by name, created date or last change; A-Z section headers.
- Real VCF sharing (WhatsApp, Telegram, email…) for one contact or the selection, plus save-as-VCF.
- Phone numbers: `+98 921 479 7283`, `0098…`, `98…`, `+98 0921…` and Persian/Arabic digits all become `09214797283`.
- VCF import also reads `PHOTO;VALUE=uri:data:` photos. Database upgraded to v2 (adds created/updated columns, existing data is kept).

## Firebase setup (required for accounts and cloud sync)

Firebase cannot be activated until the app owner creates and configures a Firebase project:

1. Create a project at https://console.firebase.google.com/.
2. Register an Android app with package name `com.rayansystem.phonebook`. Copy its Firebase **App ID**, the project's **Project ID**, and the Web API key.
3. In Firebase Authentication, enable the **Email/Password** provider.
4. Create a Cloud Firestore database.
5. Publish the rules from `firebase/firestore.rules`. These rules restrict each user's contacts to their own authenticated UID.
6. In GitHub repository Settings → Secrets and variables → Actions, add:
   - `FIREBASE_API_KEY`
   - `FIREBASE_APP_ID`
   - `FIREBASE_PROJECT_ID`
7. Run the GitHub Actions workflow again. The account screen then supports registration, sign-in, password-reset email, manual sync, and background sync every 15 minutes when network is available. Enable Email/Password in Firebase Authentication and verify your email templates before production use.

Cloud sync is a merge service keyed by normalized phone number (or name/email when there is no number). It syncs new and changed contacts. Contact deletions are propagated through Firestore tombstone records. Firestore transport/storage protections apply, but this implementation is not end-to-end encrypted. The separate `.rpb` AES-GCM backup remains the encrypted backup option.

## Persistent release signing (required for seamless updates)

A signed APK can only update an installed APK when it uses the same signing key. GitHub's temporary debug runners do not preserve their generated debug keystore. Before the first stable release, create and securely preserve a keystore:

```bash
keytool -genkeypair -v -keystore rayan-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias rayanphonebook
```

Convert the file to Base64 and add these GitHub Actions repository secrets:

- `ANDROID_KEYSTORE_BASE64` (Base64 content of the JKS file)
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS` (for the command above: `rayanphonebook`)
- `ANDROID_KEY_PASSWORD`

On Windows PowerShell, create the Base64 value with:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("rayan-release.jks"))
```

The workflow then produces `RayanPhonebook-release-apk`. Keep the keystore and passwords in a safe, backed-up location. If they are lost, future seamless updates under the same application ID are not possible. Because earlier debug builds were signed by temporary GitHub runners, the first installation of the persistent signed release may require uninstalling the old debug build. Export contacts to VCF or make an encrypted backup first.

## Build on GitHub

The workflow is `.github/workflows/build.yml`. Each run builds `RayanPhonebook-debug-apk`. If signing secrets are configured, it also builds `RayanPhonebook-release-apk`.

## Developer contact

- Phone / WhatsApp: +98 921 479 7283
- Telegram: https://t.me/+989214797283 (availability depends on Telegram phone-number privacy settings)
- Email: rayansystem.namin@gmail.com
