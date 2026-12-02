package com.talisik.reserba.config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.UserRecord;
import com.google.cloud.firestore.Firestore;
import com.talisik.reserba.util.TimeUtil;

/** One-time, opt-in importer of the former mock store's demo data. */
@Component
@ConditionalOnProperty(name = "firebase.demo-seed.enabled", havingValue = "true")
public class DemoDataSeeder implements ApplicationRunner {
    private final Firestore firestore;
    private final FirebaseAuth auth;

    public DemoDataSeeder(Firestore firestore, FirebaseApp app) {
        this.firestore = firestore;
        this.auth = FirebaseAuth.getInstance(app);
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Map<String, DemoUser> users = seedUsers();
        seedRooms();
        seedReservations(users);
        seedBlocks();
        seedNotifications(users);
        System.out.println("Demo data seed completed. Review Firebase Authentication and Firestore.");
    }

    private Map<String, DemoUser> seedUsers() throws Exception {
        Map<String, DemoUser> users = new LinkedHashMap<>();
        users.put("u_admin", new DemoUser("Room", "", "Administrator", "admin@reserba.edu", "admin123", "ADMIN", "ADMIN-001", "Facilities Office", "ACTIVE"));
        users.put("u_student", new DemoUser("Maria", "", "Santos", "student@school.edu", "123456", "STUDENT", "240-00124", "College of Computer Studies", "ACTIVE"));
        users.put("u_faculty", new DemoUser("Prof.", "", "Reyes", "faculty@school.edu", "123456", "FACULTY", "102-00020", "Faculty meeting - department", "ACTIVE"));
        users.put("u_p1", new DemoUser("Juan", "D.", "Cruz", "juan@school.edu", "123456", "STUDENT", "240-00311", "Student Council / Student Government", "PENDING"));
        users.put("u_p2", new DemoUser("Ana", "", "Lopez", "ana@school.edu", "123456", "STUDENT", "231-01180", "College of Computer Studies", "PENDING"));

        Map<String, DemoUser> resolved = new LinkedHashMap<>();
        for (var entry : users.entrySet()) {
            String oldId = entry.getKey();
            DemoUser demo = entry.getValue();
            UserRecord firebaseUser = findOrCreateAuthUser(oldId, demo);
            DemoUser actual = new DemoUser(demo.firstName(), demo.middleName(), demo.lastName(), demo.email(), demo.password(),
                    demo.role(), demo.idNumber(), demo.organization(), demo.accountStatus(), firebaseUser.getUid());
            resolved.put(oldId, actual);

            Map<String, Object> profile = fields(
                    "uid", firebaseUser.getUid(), "firstName", actual.firstName(), "middleName", actual.middleName(),
                    "lastName", actual.lastName(), "email", firebaseUser.getEmail(), "role", actual.role(),
                    "idNumber", actual.idNumber(), "organization", actual.organization(),
                    "accountStatus", actual.accountStatus(), "verifiedBy", "", "adminRemarks", "", "createdAt", System.currentTimeMillis());
            createIfMissing("users", firebaseUser.getUid(), profile);
        }
        return resolved;
    }

    private UserRecord findOrCreateAuthUser(String desiredUid, DemoUser demo) throws FirebaseAuthException {
        UserRecord record;
        try {
            record = auth.getUserByEmail(demo.email());
            // These are dedicated sample identities from the old mock store; restore their documented demo passwords.
            record = auth.updateUser(new UserRecord.UpdateRequest(record.getUid()).setPassword(demo.password()));
        } catch (FirebaseAuthException e) {
            if (e.getAuthErrorCode() != com.google.firebase.auth.AuthErrorCode.USER_NOT_FOUND) throw e;
            try {
                record = auth.createUser(new UserRecord.CreateRequest().setUid(desiredUid)
                        .setEmail(demo.email()).setPassword(demo.password())
                        .setDisplayName(demo.firstName() + " " + demo.lastName()));
            } catch (FirebaseAuthException uidError) {
                if (uidError.getAuthErrorCode() != com.google.firebase.auth.AuthErrorCode.UID_ALREADY_EXISTS) throw uidError;
                record = auth.getUser(desiredUid);
                if (!demo.email().equalsIgnoreCase(record.getEmail())) throw uidError;
                record = auth.updateUser(new UserRecord.UpdateRequest(record.getUid()).setPassword(demo.password()));
            }
        }
        return record;
    }

    private void seedRooms() throws Exception {
        Object[][] rooms = {
                {"r301", "Room 301 - CCS Lab", "Main Building", "3rd Floor", "CLASSROOM", 40, List.of("Projector", "Whiteboard"), "Computer lab with 40 workstations."},
                {"r302", "Room 302", "Main Building", "3rd Floor", "CLASSROOM", 35, List.of("Projector", "Whiteboard"), ""},
                {"r305", "Room 305", "Main Building", "3rd Floor", "CLASSROOM", 45, List.of("Projector", "Whiteboard", "Microphone"), ""},
                {"mrA", "Meeting Room A", "Main Building", "2nd Floor", "MEETING", 12, List.of("Projector", "Whiteboard"), ""},
                {"mrB", "Meeting Room B", "Annex Building", "1st Floor", "MEETING", 20, List.of("Projector", "Whiteboard"), ""},
                {"hall", "Activity Hall", "Student Center", "Ground Floor", "ACTIVITY", 120, List.of("Projector", "Microphone"), ""},
        };
        for (Object[] room : rooms) {
            createIfMissing("rooms", (String) room[0], fields("roomId", room[0], "name", room[1], "building", room[2],
                    "floor", room[3], "type", room[4], "capacity", room[5], "equipment", room[6],
                    "openTime", "07:00", "closeTime", "21:00", "bufferMinutes", 20,
                    "isActive", true, "description", room[7]));
        }
    }

    private void seedReservations(Map<String, DemoUser> users) throws Exception {
        long now = System.currentTimeMillis();
        addReservation("s1", "r301", "u_student", "Student Council", "Student Council / Student Government", 2, "11:00", "13:00", "Officers planning meeting", 30, "APPROVED", "Approved. Please tidy up.", users, now);
        addReservation("s2", "r301", "u_faculty", "Prof. Reyes", "Faculty meeting - department", 2, "14:00", "15:30", "Review session for midterms", 35, "PENDING", "", users, now);
        addReservation("s3", "r301", "u_student", "Maria Santos", "College of Computer Studies", 2, "14:30", "16:00", "General meeting of members", 40, "PENDING", "", users, now);
        addReservation("s4", "mrA", "u_student", "Maria Santos", "College of Computer Studies", 3, "09:00", "10:30", "Officers' weekly sync", 8, "PENDING", "", users, now);
        addReservation("s5", "hall", "u_student", "Maria Santos", "College of Computer Studies", 4, "13:00", "16:00", "Freshmen orientation workshop", 80, "APPROVED", "Approved. Sound check at 12:30.", users, now);
        addReservation("s6", "r302", "u_student", "Maria Santos", "College of Computer Studies", -3, "10:00", "12:00", "Hackathon planning session", 25, "COMPLETED", "", users, now);
        addReservation("s7", "mrB", "u_student", "Maria Santos", "College of Computer Studies", -2, "15:00", "17:00", "Alumni talk preparation", 15, "REJECTED", "Room reserved for a school event.", users, now);
    }

    private void addReservation(String id, String roomId, String oldRequesterId, String requesterName, String organization,
                                int offset, String start, String end, String purpose, int attendees, String status,
                                String remarks, Map<String, DemoUser> users, long now) throws Exception {
        String date = TimeUtil.dateOffset(offset);
        String uid = users.get(oldRequesterId).uid();
        createIfMissing("reservations", id, fields("reservationId", id, "roomId", roomId,
                "roomName", roomName(roomId), "requesterId", uid, "requesterName", requesterName,
                "organization", organization, "date", date, "startTime", start, "endTime", end,
                "startMillis", TimeUtil.toMillis(date, start), "endMillis", TimeUtil.toMillis(date, end),
                "purpose", purpose, "equipmentNeeded", List.of("Projector"), "attendees", attendees,
                "status", status, "adminRemarks", remarks,
                "reviewedBy", "PENDING".equals(status) ? "" : users.get("u_admin").uid(), "createdAt", now, "updatedAt", now));
    }

    private void seedBlocks() throws Exception {
        String date = TimeUtil.dateOffset(5);
        createIfMissing("blockedDates", "b1", fields("blockId", "b1", "roomId", "r302", "date", date,
                "startTime", "07:00", "endTime", "21:00", "reason", "Maintenance", "createdBy", "u_admin"));
    }

    private void seedNotifications(Map<String, DemoUser> users) throws Exception {
        long now = System.currentTimeMillis();
        addNotice("n_student_approved", users.get("u_student").uid(), "Reservation approved", "Activity Hall was approved. Remarks: Approved. Sound check at 12:30.", "s5", now);
        addNotice("n_student_rejected", users.get("u_student").uid(), "Reservation rejected", "Meeting Room B was rejected. Reason: Room reserved for a school event.", "s7", now);
        addNotice("n_admin_request", users.get("u_admin").uid(), "New reservation request", "Prof. Reyes requested Room 301 - CCS Lab.", "s2", now);
        addNotice("n_admin_account", users.get("u_admin").uid(), "New account to verify", "Juan D. Cruz (240-00311) registered.", "", now);
    }

    private void addNotice(String id, String userId, String title, String message, String reservationId, long createdAt) throws Exception {
        createIfMissing("notifications", id, fields("notificationId", id, "userId", userId, "title", title,
                "message", message, "reservationId", reservationId, "isRead", false, "createdAt", createdAt));
    }

    private void createIfMissing(String collection, String id, Map<String, Object> data) throws Exception {
        var reference = firestore.collection(collection).document(id);
        if (!reference.get().get().exists()) reference.set(data).get();
    }

    private static String roomName(String roomId) {
        return switch (roomId) {
            case "r301" -> "Room 301 - CCS Lab";
            case "r302" -> "Room 302";
            case "r305" -> "Room 305";
            case "mrA" -> "Meeting Room A";
            case "mrB" -> "Meeting Room B";
            default -> "Activity Hall";
        };
    }

    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }

    private record DemoUser(String firstName, String middleName, String lastName, String email, String password,
                            String role, String idNumber, String organization, String accountStatus, String uid) {
        DemoUser(String firstName, String middleName, String lastName, String email, String password,
                 String role, String idNumber, String organization, String accountStatus) {
            this(firstName, middleName, lastName, email, password, role, idNumber, organization, accountStatus, "");
        }
    }
}
