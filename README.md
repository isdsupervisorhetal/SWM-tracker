# SWM Daily Work Status — SMC Solid Waste Management Department

A self-hosted daily project/work-status system. Employees log in every day and update the status of each project assigned to them, with site photos. Admins see a live, consolidated dashboard of everyone, manage users, projects and dropdowns, and send remarks (one-to-one or broadcast) that employees can answer with text or photos.

Everything — database, photos, backups — stays on the **admin's own PC**.

```
swm-tracker/
├── server/                     ← runs on the admin PC (web app + database + photo storage)
│   ├── start-server.bat        ← double-click to start
│   ├── allow-firewall.bat      ← run once as Administrator (lets mobiles/PCs connect)
│   ├── install-autostart.bat   ← optional: start the server automatically at Windows login
│   ├── server.js, db.js        ← server code
│   ├── public/                 ← web application (admin + employee screens)
│   ├── node_modules/           ← already included (no internet needed)
│   └── data/                   ← created on first run: swm.db, uploads/ (photos), backups/, secret.key
├── desktop/                    ← Windows desktop app source (the ready installer is delivered separately)
├── android/                    ← Android app source (Android Studio project)
└── .github/workflows/          ← builds the Android APK automatically on GitHub
```

---

## 1. Install on the admin PC — Desktop app (recommended, ~5 minutes)

The **Windows desktop app** (`SWM-Daily-Work-Status-Setup-1.0.0.exe`) contains everything, including the server. **Node.js does not need to be installed.**

1. Double-click **SWM-Daily-Work-Status-Setup-1.0.0.exe**. If Windows shows *"Windows protected your PC"*, click **More info → Run anyway** (the app is not digitally signed). Click **Next → Install → Finish**. No administrator rights are needed.
2. On first start choose **"This is the admin / server PC"**. Keep the data folder (`Documents\SWM-Data`) or click *Browse* to choose another one, then click **Save & start**.
3. When **Windows Firewall** asks, tick **Private** (and **Domain**) networks and click **Allow access**, so mobiles and other PCs can connect.
4. Log in with `admin` / `Admin@123` and set your own password.
5. **Closing the window does not stop the server.** The app keeps running in the system tray (near the clock) so employees can keep submitting. Right-click the tray icon to:
   * copy the server address for employees
   * open the data folder
   * turn on **Start automatically with Windows** (recommended)
   * **Quit**, which stops the server
6. **Other office PCs:** install the same Setup file and choose **"Connect to the admin PC"**. Enter the address, e.g. `http://192.168.1.10:8080`, click **Test**, then **Save & start**.
7. The desktop app shows a Windows notification when a new remark or a new reply arrives.

> **Already using the server folder version?** Stop it (close its black window). In the desktop app, choose *This is the admin / server PC* and select the old `server\data` folder as the data folder. All users, updates and photos carry over. Never run both on the same port at the same time.

> **Uninstalling** the app (Windows Settings → Apps) does **not** delete the data folder.

## 1A. Alternative — run the server folder with Node.js

Use this method only if the desktop app cannot be installed on the admin PC.

1. Install **Node.js 24 LTS** (Windows Installer .msi) from https://nodejs.org — accept all defaults. (Node 22.13 or newer also works.)
2. Copy the `server` folder to a permanent place, e.g. `D:\SWM-Status\server`.
3. Right-click **`allow-firewall.bat` → Run as administrator** (allows other PCs/mobiles on the network to connect on port 8080).
4. Double-click **`start-server.bat`**. A black window opens showing two addresses — **On this PC:** `http://localhost:8080` and **For other PCs/mobiles:** `http://192.168.x.x:8080`. Keep this window open (minimise it). Closing it stops the application.
5. Optional: double-click **`install-autostart.bat`** so the server starts automatically whenever you log in to Windows.

> **Tip:** Ask SMC IT to give the admin PC a **fixed (static) IP address**, otherwise the address may change after a restart and phones will need the new address.

## 2. First login (admin)

1. Open `http://localhost:8080` on the admin PC.
2. Log in with **User ID `admin`** and password **`Admin@123`**.
3. You will be forced to set your own password immediately.

## 3. Setting up the department (admin)

| Step | Where | What to do |
|---|---|---|
| Add other admins | Employees & Admins → New user → Role = Administrator | Any number of admins are allowed. |
| Add employees | Employees & Admins → New user | A temporary password is generated (or type one). Copy it or send it by WhatsApp. Only admins can create users. |
| Create projects | Projects → New project | Tick the employees handling each project. One employee can have many projects; one project can have many employees. |
| Status dropdown | Dropdowns & Form | Add/rename/recolour/re-order/remove **Current Status** options. Changes appear for **all users instantly**. |
| Extra form fields | Dropdowns & Form → Add field | e.g. *Zone*, *Ward*, *Quantity (MT)*, *Target date*, *Issue faced* — dropdown, text, number, % or date; required or optional. |
| Control who may add options | Dropdowns & Form / Settings | Switch on/off: employees adding their own projects; employees adding new status options; employees adding options to each custom dropdown. |

## 4. Employees

* Open the server address (e.g. `http://192.168.1.10:8080`) in the browser or the Android app, log in with the ID/password from the admin, and **set a new password at first login** (mandatory).
* **First login:** if no project is assigned yet, the dashboard asks them to type the names of their assigned projects. Each project immediately appears in their project dropdown.
* **Daily update:** Submit Update → date → project → current status → progress % → any extra fields → remarks → **Take photo / Gallery** → Submit. Photos are compressed on the phone automatically to save data.
* **New project later:** choose **＋ Add new project…** in the project dropdown.
* **New status:** choose **＋ Add new status…** in the status dropdown (if the admin allows) — it becomes available to **all users at once**.
* **My Updates:** history with edit/delete. **Inbox:** remarks from admins, reply with text and/or photo.
* Everyone can change their password any time from **Profile & Password**.

## 5. Admin features

* **Dashboard** — filter by Today / 7 / 30 / 90 days, custom dates, zone:
  employees updated today (ring %), pending today (with **Remind all** button), active projects, unread replies, updates and photos in period; daily submissions chart; project status donut; 14-day compliance heat-map; employee-wise and zone-wise charts; searchable **latest status of every project** with photo thumbnails; recent site photo gallery.
* **Photos:** shown small everywhere; **click any photo to open it large** (arrow keys / swipe for next, download button).
* **All Updates** — filter by employee, project, status, dates, text, "with photos"; **Export to Excel (CSV)**.
* **Remarks & Replies** — send to selected employees, a whole zone, or **broadcast to all**; priority (normal/high/urgent); optional photo. See who has read it, open each employee's conversation and reply.
* **Passwords** — click the 👁 icon to view a user's current password (hides again after 15 seconds), or **Reset** to issue a new temporary password. Every view/reset is recorded in the **Activity Log**. Viewing can be switched off in Settings.
* **Settings & Backup** — app name, photo rules (mandatory photo, max photos), the server address to give staff, and **Download database backup**.

## 6. Android app

There are two ways to put it on Android phones:

**A. Quickest — no installation file needed**
Open the server address in **Chrome** on the phone → ⋮ menu → **Add to Home screen**. It opens like an app.

**B. Installable APK (recommended for field staff)**
The `android` folder is a complete Android Studio project (camera + gallery upload, pull-to-refresh, downloads, offline screen, "Change server address").

* *With Android Studio:* File → Open → select the `android` folder → wait for Gradle sync → **Build → Build App Bundle(s)/APK(s) → Build APK(s)**. The APK is at `android/app/build/outputs/apk/debug/app-debug.apk`.
* *Without Android Studio:* upload the whole `swm-tracker` folder to a (private) GitHub repository → **Actions** tab → **Build Android APK** → **Run workflow**. After ~5 minutes download **SWM-Status-APK** from the run's *Artifacts*.

Install the APK on phones (allow "Install unknown apps" for the file manager/WhatsApp once). On first open the app asks for the **server address** shown on the admin PC (e.g. `http://192.168.1.10:8080`). It can be changed later from Profile & Password or from the "Server not reachable" screen.

## 7. Network — important

The server runs on the admin PC, so phones and PCs must be able to reach that PC:

* **Inside SMC offices / office Wi-Fi (LAN):** works directly with `http://<admin-PC-IP>:8080`.
* **Field staff on mobile data (4G/5G):** the admin PC is not reachable from the internet by default. Ask SMC IT for one of these: SMC VPN on the phones, a port-forward/public IP to the admin PC (preferably with HTTPS), or a secure tunnel. Without one of these, field staff can submit only when connected to the office network.

## 8. Backup & safety

* **Database backup:** Settings & Backup → *Download database backup* (also saved in `data/backups`). Do this weekly.
* **Photos:** copy the `data/uploads` folder to a pen-drive/network drive periodically.
* **Full backup = the entire `data` folder.** To move to a new PC, copy the `server` folder including `data`.
* Keep `data/secret.key` safe — it is needed to view stored passwords. If it is lost, logins still work, but you'll need to use Reset Password instead of viewing.
* Passwords are stored as one-way hashes for login (bcrypt) plus an AES-256 encrypted copy (only for the admin "view password" feature). Sessions expire after 30 days; repeated wrong passwords are blocked for 15 minutes.

## 9. Troubleshooting

| Problem | Fix |
|---|---|
| "Node.js is not installed" | Install Node.js 24 LTS and restart the PC. |
| Phone can't open the address | Same network? Server window open? `allow-firewall.bat` run as administrator? Correct IP (see server window / Settings page)? |
| Port 8080 already used | Edit `start-server.bat`, change `set PORT=8080` to e.g. `8090`, and use that port everywhere (and in the firewall rule). |
| Employee forgot password | Employees & Admins → 👁 to view, or 🔑 to reset. |
| A status option should no longer be used | Dropdowns & Form → 🗑. If it is used in old updates it is hidden from the dropdown but history is kept. |
