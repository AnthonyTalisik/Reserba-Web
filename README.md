<div align="center">

# 📅 Reserba

**Campus room reservation, made simple.**

Find a free room. Request it in seconds. No more double-booked classrooms.

![React](https://img.shields.io/badge/React-19-61DAFB?logo=react&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-backend-6DB33F?logo=springboot&logoColor=white)
![Firebase](https://img.shields.io/badge/Firebase-Firestore-FFCA28?logo=firebase&logoColor=black)

</div>

---

## ✨ What is Reserba?

Schools run on shared rooms, and booking them usually means paper forms, group chats and clashing schedules.
**Reserba** puts it all in one place:

- 🎓 **Students and faculty** register, get verified, and (in later increments) browse rooms and send reservation requests.
- 🛡️ **Room administrators** verify new accounts and, in later increments, approve or reject requests.
- 🚫 **No double bookings.** The server checks every request against approved bookings, blocked dates and a 20-minute gap between reservations.

## ✅ Project Development Increment 1: User Accounts and Authentication

| Feature | What it does |
|---|---|
| **Account registration** | Firebase Authentication manages email and password. Firestore stores the profile, ID number, role and verification status. Roles: Student or Faculty. |
| **Admin verification** | New accounts start as *Pending*. The administrator approves or rejects them (with remarks) before they can log in. |
| **Login / Logout** | Firebase Authentication signs users in. Spring Boot verifies Firebase ID tokens on protected API requests. |
| **Role-based dashboards** | Student, Faculty and Administrator each get their own dashboard, redirect after login and menu. |
| **Access control** | Frontend route guards **and** backend checks: no token gives `401`, a non-admin on `/api/admin/**` gives `403`. |

> The room browsing and booking pages are not part of this increment yet.

## 🧰 Tech stack

- **Frontend:** React + Vite (`frontend/`)
- **Backend:** Spring Boot, Java 21 (`backend/`)
- **Database:** Firebase Firestore (`users`, `rooms`, `reservations`, `blockedDates`, `notifications`)
- **Authentication:** Firebase Authentication (Email/Password)

## ▶️ Run it locally

You need **Node.js 20+**, **JDK 21+** and **Git**.

### 1. Clone

```bash
git clone https://github.com/AnthonyTalisik/Reserba-Web.git
cd Reserba-Web
```

### 2. Configure the backend

Set the service-account file path in the same PowerShell terminal where you will run the backend.
Keep the JSON file outside the repository and never commit or share it:

```powershell
$env:GOOGLE_APPLICATION_CREDENTIALS = 'C:\secure\reserba-service-account.json'
$env:FIREBASE_PROJECT_ID = 'reserba-web'
```

Replace the example path with your downloaded service-account file path. The web config belongs in
`frontend/.env.local`; it is separate from this private server credential.

### 3. Start the backend (terminal 1)

```bash
cd backend
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

Runs on http://localhost:8080. Check it at http://localhost:8080/api/health.

### 4. Start the frontend (terminal 2)

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173.

### 5. Seed demo data and verify storage

The old mock-store demo accounts and sample records can be imported once by setting
`FIREBASE_DEMO_SEED_ENABLED=true` in the backend terminal before starting Spring Boot. Remove the
variable after the import. The seeder only adds missing Firestore documents.

1. Register a test account in the website. Firebase Console → **Authentication → Users** should show it.
2. Firestore → **Data** should show a `users` document with the same Firebase UID and the starter `rooms` documents. Passwords are kept in Firebase Authentication, not in Firestore.
3. The imported demo administrator is already active. Use **Manage rooms** or **Verify accounts** to explore the admin workflows.
4. Register a second test account. As admin, approve it in **Verify accounts**. Then create a reservation and check the `reservations` and `notifications` collections.
5. Restart the backend and refresh the app. The Firestore documents should remain.

Firestore stays in Production mode; the website talks to Spring Boot, and the backend uses its service account to access the collections. The current service serializes requests for one backend process, which suits local development. A multi-instance production deployment should move booking updates to Firestore transactions.

## 📁 Project structure

```
Reserba-Web/
├── backend/    Spring Boot API (auth, rooms, reservations, admin)
├── frontend/   React app
├── docs/       API reference, SRS and completion report
└── README.md
```

## 🗺️ Roadmap

- [x] Spring Boot API with all booking rules
- [x] Registration, login/logout and role-based dashboards (Increment 1)
- [ ] Verify Firestore storage end to end
- [ ] Connect room browsing and reservation requests to the API
- [ ] Admin review of requests, notifications, profile editing
- [ ] Deploy

## 👤 Author

Made by **Anthony Talisik**.
