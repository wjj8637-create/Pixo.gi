# Pixo Veo backend (Cloud Run)

The Android app calls this service for Veo generation. Gemini credentials stay in
Google Secret Manager and are never sent to the app. Requests are accepted only
with a valid Firebase App Check token for the configured Firebase app.

## Configure Firebase

1. Create/register the Android app in a Firebase project using application ID
   `com.aistudio.aivideocreator.vdxqtr`.
2. Enable App Check for the Android app and select Play Integrity. Register the
   Play signing certificate with Play Integrity before distributing through Play.
3. Record the Firebase app ID, Web API key, project ID, and numeric project number.
   The app ID and API key are public Firebase configuration values, not secrets.

## Deploy the backend

Use a billing-enabled Google Cloud project. Enable Cloud Run, Cloud Build,
Artifact Registry, Secret Manager, and the Generative Language API. Restrict the
Gemini API key to the Generative Language API and configure provider quotas and
billing alerts.

```sh
gcloud config set project YOUR_GCP_PROJECT_ID
gcloud secrets create pixo-gemini-api-key
read -rs -p 'Gemini API key: ' GEMINI_API_KEY
printf '\n'
printf '%s' "$GEMINI_API_KEY" | gcloud secrets versions add pixo-gemini-api-key \
  --data-file=-
unset GEMINI_API_KEY
gcloud iam service-accounts create pixo-veo-runtime
gcloud secrets add-iam-policy-binding pixo-gemini-api-key \
  --member="serviceAccount:pixo-veo-runtime@YOUR_GCP_PROJECT_ID.iam.gserviceaccount.com" \
  --role=roles/secretmanager.secretAccessor
gcloud run deploy pixo-veo \
  --source backend/veo \
  --region YOUR_REGION \
  --allow-unauthenticated \
  --service-account=pixo-veo-runtime@YOUR_GCP_PROJECT_ID.iam.gserviceaccount.com \
  --set-secrets GEMINI_API_KEY=pixo-gemini-api-key:latest \
  --set-env-vars FIREBASE_PROJECT_NUMBER=YOUR_FIREBASE_PROJECT_NUMBER,FIREBASE_APP_ID=YOUR_FIREBASE_APP_ID \
  --min 0 \
  --max 3 \
  --timeout 3600
```

Cloud Run must be public at the transport layer because mobile clients cannot use
Google Cloud IAM credentials. The service itself verifies Firebase App Check on
every generation, status, and download request. Keep the Gemini API key restricted,
monitor Cloud Run and Gemini quotas, and configure billing alerts; App Check is
app attestation, not user authentication.

## Configure Android builds

Set these Gradle properties in an untracked `~/.gradle/gradle.properties` file,
or pass them as `-P` arguments in a controlled release build:

```properties
pixoVeoBackendUrl=https://YOUR_CLOUD_RUN_SERVICE_URL
pixoFirebaseAppId=1:PROJECT_NUMBER:android:APP_HASH
pixoFirebaseApiKey=YOUR_FIREBASE_WEB_API_KEY
pixoFirebaseProjectId=YOUR_FIREBASE_PROJECT_ID
```

Do not put the Gemini API key in Gradle properties, the APK, or GitHub Actions
build variables. Store it only in Secret Manager. Missing Firebase/backend
configuration disables Veo with an explicit error rather than falling back to a
direct Gemini API call.

## Signed Play release

For the manual `Build signed Pixo GI Play bundle` workflow, add these GitHub
repository secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD`. Add the four non-secret Firebase
and backend values above as repository variables named
`PIXOGI_VEO_BACKEND_URL`, `PIXOGI_FIREBASE_APP_ID`,
`PIXOGI_FIREBASE_API_KEY`, and `PIXOGI_FIREBASE_PROJECT_ID`. Keep the keystore
and its passwords out of the repository and chat. The workflow produces a signed
Android App Bundle; Google Play App Signing and store listing/review still need
to be completed in Play Console.

## Background processing

Veo generation and video export use persistent long-running WorkManager jobs with
foreground notifications. Veo uses the data-sync service type; video export uses
the media-processing type on Android 15+ and falls back to data-sync on older
versions. Work resumes after ordinary process/network interruption; Android can
still stop work if the user force-stops the app or revokes required permissions.
