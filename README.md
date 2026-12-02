# Vacancy Alert 1.0

Finds new **English Assistant Professor / Lecturer** posts (permanent and contractual) from 27 sources across India, twice a day, and shows them in an Android app.

## How it works
- **checker/** – visits the sources at 8 AM and 6 PM (India time) and writes the list to `data/vacancies.json`.
- **android/** – the app. It reads that list, notifies you about new posts, and reminds you about the last dates of posts you've saved.
- **sources.json** – the list of websites. Add or remove sources here.
- **data/health.json** – shows which sources worked on the last check.

## One-time setup

1. **Make a GitHub account** at github.com (free).
2. **Create a repository:** click **+** (top right) → **New repository**.
   - Name: `vacancy-alert`
   - Choose **Public** (the app needs to read the list without a password).
   - Tick **Add a README file**, then click **Create repository**.
3. **Upload the files:** unzip `vacancy-alert.zip` on your computer. In the repository, click **Add file → Upload files**. Open the unzipped `vacancy-alert` folder, select **everything inside it** (including the `.github` folder), drag it into the browser, then click **Commit changes**.
   - On a Mac, the `.github` folder is hidden. Press **Cmd + Shift + .** in Finder to show it.
4. **Allow the robot to save results:** go to **Settings → Actions → General**. Under *Workflow permissions*, choose **Read and write permissions**, then click **Save**.
5. **Run the first check:** go to the **Actions** tab. Click **Check for vacancies** on the left, then **Run workflow → Run workflow**. It takes about 5–15 minutes.
6. **Get the app:** in the **Actions** tab, **Build the app (APK)** should already be running or finished (green tick). If it isn't, run it the same way as step 5.
   When it finishes, open the repository's **Releases** (right side of the main page) and download **VacancyAlert.apk** on your phone.
7. **Install:** open the downloaded file on your phone. Android will ask to allow installs from your browser or file manager; allow it, then tap **Install**. When the app opens, allow notifications.

That's it. Checks run on their own from now on.

## If something looks wrong
- **A source isn't working:** open `data/health.json`. Sources marked `"ok": false` couldn't be reached on the last check.
- **The build failed (red cross):** open the failed run, copy the red error text, and send it to Claude.
- **Updating the app:** when the app code changes, a new APK appears in Releases. Install it over the old one; your saved posts stay.
