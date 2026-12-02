package com.talisik.reserba.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QuerySnapshot;
import com.google.cloud.firestore.WriteBatch;
import org.springframework.stereotype.Service;

import com.talisik.reserba.ApiException;
import com.talisik.reserba.model.Block;
import com.talisik.reserba.model.CheckResult;
import com.talisik.reserba.model.Notice;
import com.talisik.reserba.model.Requests;
import com.talisik.reserba.model.Reservation;
import com.talisik.reserba.model.ReviewView;
import com.talisik.reserba.model.Room;
import com.talisik.reserba.model.RoomView;
import com.talisik.reserba.model.Slot;
import com.talisik.reserba.model.User;
import com.talisik.reserba.util.TimeUtil;
import static com.talisik.reserba.util.TimeUtil.conflicts;
import static com.talisik.reserba.util.TimeUtil.formatDate;
import static com.talisik.reserba.util.TimeUtil.formatRange;
import static com.talisik.reserba.util.TimeUtil.minutes;
import static com.talisik.reserba.util.TimeUtil.overlaps;
import static com.talisik.reserba.util.TimeUtil.toMillis;

/**
 * Application rules (BR-01 .. BR-15). Each request refreshes these working lists from Firestore,
 * then writes them back before returning. FirestoreSyncInterceptor serializes requests for this
 * single-server prototype. Production multi-instance deployments should move these operations to
 * Firestore transactions.
 */
@Service
public class ReserbaService {
    public static final int MAX_PENDING = 3;            // BR-11
    public static final int MAX_DURATION_HOURS = 4;     // BR-04
    public static final int MIN_ADVANCE_HOURS = 24;     // BR-03
    public static final int MAX_ADVANCE_DAYS = 30;      // BR-03
    private static final long HOUR = 3_600_000L;
    private static final long DAY = 86_400_000L;

    private static final Pattern ID_PATTERN = Pattern.compile("^\\d{3}-\\d{5}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE_FORMAT = Pattern.compile("^\\+?[0-9](?:[0-9\\s().-]*[0-9])?$");

    private final List<User> users = new ArrayList<>();
    private final List<Room> rooms = new ArrayList<>();
    private final List<Reservation> reservations = new ArrayList<>();
    private final List<Block> blocks = new ArrayList<>();
    private final List<Notice> notices = new ArrayList<>();
    private final Firestore firestore;

    public ReserbaService(Firestore firestore) {
        this.firestore = firestore;
    }

    /** Refresh the single-process working set from Firestore before handling an API request. */
    public synchronized void reloadFromFirestore() {
        users.clear();
        users.addAll(loadCollection("users", User.class));
        rooms.clear();
        rooms.addAll(loadCollection("rooms", Room.class));
        reservations.clear();
        reservations.addAll(loadCollection("reservations", Reservation.class));
        blocks.clear();
        blocks.addAll(loadCollection("blockedDates", Block.class));
        notices.clear();
        notices.addAll(loadCollection("notifications", Notice.class));
        if (rooms.isEmpty()) seedRooms();
    }

    /** Persist the ERD collections after each API request. */
    public synchronized void persistToFirestore() {
        replaceCollection("users", users, u -> u.uid);
        replaceCollection("rooms", rooms, r -> r.roomId);
        replaceCollection("reservations", reservations, r -> r.reservationId);
        replaceCollection("blockedDates", blocks, b -> b.blockId);
        replaceCollection("notifications", notices, n -> n.notificationId);
    }

    private <T> List<T> loadCollection(String name, Class<T> type) {
        try {
            QuerySnapshot snapshot = firestore.collection(name).get().get(15, TimeUnit.SECONDS);
            return snapshot.getDocuments().stream().map(doc -> doc.toObject(type))
                    .filter(java.util.Objects::nonNull).toList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading Firestore collection " + name, e);
        } catch (Exception e) {
            throw new IllegalStateException("Could not load Firestore collection " + name, e);
        }
    }

    private <T> void replaceCollection(String name, List<T> items, Function<T, String> idOf) {
        try {
            CollectionReference collection = firestore.collection(name);
            QuerySnapshot existing = collection.get().get(15, TimeUnit.SECONDS);
            Set<String> ids = new HashSet<>();
            items.forEach(item -> ids.add(idOf.apply(item)));
            WriteBatch batch = firestore.batch();
            int writes = 0;
            for (DocumentSnapshot doc : existing.getDocuments()) {
                if (!ids.contains(doc.getId())) {
                    batch.delete(doc.getReference());
                    writes++;
                }
            }
            for (T item : items) {
                String id = idOf.apply(item);
                if (id == null || id.isBlank()) throw new IllegalStateException("Firestore document ID is missing in " + name);
                batch.set(collection.document(id), item);
                writes++;
            }
            if (writes > 0) batch.commit().get(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while saving Firestore collection " + name, e);
        } catch (Exception e) {
            throw new IllegalStateException("Could not save Firestore collection " + name, e);
        }
    }

    private static String newId(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    // ------------------------------------------------------------------ lookups
    public synchronized User findUser(String uid) {
        return users.stream().filter(u -> u.uid.equals(uid)).findFirst().orElse(null);
    }

    private Room room(String id) {
        return rooms.stream().filter(r -> r.roomId.equals(id)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Room not found."));
    }

    private Reservation reservation(String id) {
        return reservations.stream().filter(r -> r.reservationId.equals(id)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Reservation not found."));
    }

    private List<String> adminIds() {
        return users.stream().filter(u -> "ADMIN".equals(u.role)).map(u -> u.uid).toList();
    }

    // ------------------------------------------------------------- notifications (FR-12)
    private void pushNotice(String userId, String title, String message, String reservationId) {
        Notice n = new Notice();
        n.notificationId = newId("n");
        n.userId = userId;
        n.title = title;
        n.message = message;
        n.reservationId = reservationId == null ? "" : reservationId;
        n.createdAt = System.currentTimeMillis();
        notices.add(n);
    }

    public synchronized List<Notice> notificationsFor(User user) {
        return notices.stream().filter(n -> n.userId.equals(user.uid))
                .sorted(Comparator.comparingLong((Notice n) -> n.createdAt).reversed()).toList();
    }

    public synchronized void markRead(User user, String notificationId) {
        notices.stream().filter(n -> n.userId.equals(user.uid) && n.notificationId.equals(notificationId))
                .forEach(n -> n.isRead = true);
    }

    public synchronized void markAllRead(User user) {
        notices.stream().filter(n -> n.userId.equals(user.uid)).forEach(n -> n.isRead = true);
    }

    // ------------------------------------------------------------------- account profiles (FR-01)
    /** BR-12, BR-13, BR-15. The account starts as PENDING until an administrator verifies it. */
    public synchronized User register(Requests.Register req, String uid, String firebaseEmail) {
        String first = clean(req.firstName());
        String last = clean(req.lastName());
        String id = clean(req.idNumber());
        String mail = clean(firebaseEmail);
        String org = clean(req.organization());
        String role = req.role() == null ? "" : req.role().trim().toUpperCase(Locale.ROOT);

        if (uid == null || uid.isBlank() || mail.isBlank()) throw ApiException.unauthorized("Firebase sign-in is required.");
        if (first.isEmpty() || last.isEmpty()) throw ApiException.badRequest("First and last name are required.");
        if ("ADMIN".equals(role)) throw ApiException.forbidden("Administrator accounts cannot be self-registered.");
        if (!role.equals("STUDENT") && !role.equals("FACULTY")) throw ApiException.badRequest("Choose Student or Faculty.");
        if (!ID_PATTERN.matcher(id).matches()) throw ApiException.badRequest("ID number must be in the format 000-00000.");
        if (!EMAIL_PATTERN.matcher(mail).matches()) throw ApiException.badRequest("Enter a valid email address.");
        if (org.isEmpty()) throw ApiException.badRequest("Choose your organization or department.");

        // A rejected account may register again with corrected information.
        users.removeIf(u -> "REJECTED".equals(u.accountStatus)
                && (u.email.equalsIgnoreCase(mail) || u.idNumber.equals(id)));
        if (users.stream().anyMatch(u -> u.email.equalsIgnoreCase(mail))) {
            throw ApiException.conflict("That email is already registered.");
        }
        if (users.stream().anyMatch(u -> u.idNumber.equals(id))) {
            throw ApiException.conflict("That ID number is already linked to another account.");
        }

        User u = new User();
        u.uid = uid;
        u.firstName = first;
        u.middleName = clean(req.middleName());
        u.lastName = last;
        u.email = mail;
        u.role = role;
        u.idNumber = id;
        u.organization = org;
        u.accountStatus = "PENDING";
        u.createdAt = System.currentTimeMillis();
        users.add(u);
        adminIds().forEach(a -> pushNotice(a, "New account to verify", u.fullName() + " (" + u.idNumber + ") registered.", ""));
        return u;
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    /** Only the optional contact number is user-editable; identity and verification fields stay unchanged. */
    public synchronized User updateProfile(User authenticatedUser, Requests.ProfileUpdate request) {
        if (request == null) throw ApiException.badRequest("Profile details are required.");
        String phoneNumber = clean(request.phoneNumber());
        int digits = phoneNumber.replaceAll("\\D", "").length();
        if (!phoneNumber.isEmpty() && (!PHONE_FORMAT.matcher(phoneNumber).matches() || digits < 7 || digits > 15)) {
            throw ApiException.badRequest("Enter a phone number with 7 to 15 digits; spaces, +, parentheses and hyphens are allowed.");
        }

        User profile = findUser(authenticatedUser.uid);
        if (profile == null) throw ApiException.notFound("Profile not found.");
        profile.phoneNumber = phoneNumber;
        return profile;
    }

    // ---------------------------------------------------- accounts (admin, FR-11)
    public synchronized List<User> pendingAccounts() {
        return users.stream().filter(u -> "PENDING".equals(u.accountStatus)).toList();
    }

    public synchronized List<Block> blocks() {
        return List.copyOf(blocks);
    }

    public synchronized void approveAccount(String uid, User admin) {
        User u = pendingUser(uid);
        u.accountStatus = "ACTIVE";
        u.verifiedBy = admin.uid;
    }

    public synchronized void rejectAccount(String uid, String remarks, User admin) {
        if (clean(remarks).isEmpty()) throw ApiException.badRequest("Remarks are required when rejecting an account.");
        User u = pendingUser(uid);
        u.accountStatus = "REJECTED";
        u.adminRemarks = remarks.trim();
        u.verifiedBy = admin.uid;
    }

    private User pendingUser(String uid) {
        User u = findUser(uid);
        if (u == null) throw ApiException.notFound("Account not found.");
        if (!"PENDING".equals(u.accountStatus)) throw ApiException.conflict("This account was already reviewed.");
        return u;
    }

    // ------------------------------------------------ availability and conflicts
    private Reservation approvedConflict(String roomId, long start, long end, String excludeId) {
        Room room = room(roomId);
        return reservations.stream().filter(r -> r.roomId.equals(roomId) && "APPROVED".equals(r.status)
                && !r.reservationId.equals(excludeId)
                && conflicts(start, end, r.startMillis, r.endMillis, room.bufferMinutes)).findFirst().orElse(null);
    }

    private Block blockConflict(String roomId, long start, long end) {
        return blocks.stream().filter(b -> b.roomId.equals(roomId)
                && overlaps(start, end, toMillis(b.date, b.startTime), toMillis(b.date, b.endTime))).findFirst().orElse(null);
    }

    private List<Reservation> overlappingPendingOf(Reservation res) {
        Room room = room(res.roomId);
        return reservations.stream().filter(r -> "PENDING".equals(r.status)
                && !r.reservationId.equals(res.reservationId) && r.roomId.equals(res.roomId)
                && conflicts(res.startMillis, res.endMillis, r.startMillis, r.endMillis, room.bufferMinutes)).toList();
    }

    private RoomView view(Room room) {
        if (!room.isActive) return RoomView.of(room, "Unavailable", false);
        long now = System.currentTimeMillis();
        boolean blocked = blocks.stream().anyMatch(b -> b.roomId.equals(room.roomId)
                && now >= toMillis(b.date, b.startTime) && now <= toMillis(b.date, b.endTime));
        if (blocked) return RoomView.of(room, "Blocked", false);
        Reservation inUse = reservations.stream().filter(r -> r.roomId.equals(room.roomId)
                && "APPROVED".equals(r.status) && now >= r.startMillis && now <= r.endMillis).findFirst().orElse(null);
        if (inUse != null) return RoomView.of(room, "In use until " + TimeUtil.format12(inUse.endTime), false);
        return RoomView.of(room, "Free now", true);
    }

    public synchronized List<RoomView> rooms() {
        refreshStatuses();
        return rooms.stream().map(this::view).toList();
    }

    public synchronized RoomView roomView(String roomId) {
        refreshStatuses();
        return view(room(roomId));
    }

    /** Hourly day timeline for one room. */
    public synchronized List<Slot> slots(String roomId, String date) {
        Room room = room(roomId);
        List<Slot> slots = new ArrayList<>();
        int open = minutes(room.openTime);
        int close = minutes(room.closeTime);
        for (int m = open; m < close; m += 60) {
            String st = TimeUtil.hhmm(m);
            String et = TimeUtil.hhmm(Math.min(m + 60, close));
            long s = toMillis(date, st);
            long e = toMillis(date, et);
            Block block = blocks.stream().filter(b -> b.roomId.equals(roomId)
                    && overlaps(s, e, toMillis(b.date, b.startTime), toMillis(b.date, b.endTime))).findFirst().orElse(null);
            Reservation taken = reservations.stream().filter(r -> r.roomId.equals(roomId)
                    && "APPROVED".equals(r.status) && overlaps(s, e, r.startMillis, r.endMillis)).findFirst().orElse(null);
            Reservation pending = reservations.stream().filter(r -> r.roomId.equals(roomId)
                    && "PENDING".equals(r.status) && overlaps(s, e, r.startMillis, r.endMillis)).findFirst().orElse(null);
            if (block != null) slots.add(new Slot(st, et, "BLOCKED", "Blocked - " + block.reason));
            else if (taken != null) slots.add(new Slot(st, et, "TAKEN", "Taken - " + taken.organization));
            else if (pending != null) slots.add(new Slot(st, et, "PENDING", "Pending - " + pending.organization));
            else slots.add(new Slot(st, et, "AVAILABLE", "Available"));
        }
        return slots;
    }

    /** BR-14: active, free (gap and blocked dates included), enough seats, same type and equipment. */
    private List<RoomView> suggest(Room original, String date, String start, String end, int attendees,
                                   List<String> equipment) {
        long s = toMillis(date, start);
        long e = toMillis(date, end);
        int sMin = minutes(start);
        int eMin = minutes(end);
        int seats = Math.max(attendees, 1);
        return rooms.stream()
                .filter(r -> !r.roomId.equals(original.roomId) && r.isActive && r.type.equals(original.type)
                        && r.capacity >= seats && r.equipment.containsAll(equipment)
                        && sMin >= minutes(r.openTime) && eMin <= minutes(r.closeTime)
                        && blockConflict(r.roomId, s, e) == null && approvedConflict(r.roomId, s, e, null) == null)
                .sorted(Comparator.comparingInt((Room r) -> r.capacity - seats)
                        .thenComparingInt(r -> r.building.equals(original.building) ? 0 : 1))
                .map(this::view).toList();
    }

    // ------------------------------------------------------ request validation
    private long pendingCount(String userId, String excludeReservationId) {
        return reservations.stream().filter(r -> r.requesterId.equals(userId) && "PENDING".equals(r.status)
                && !r.reservationId.equals(excludeReservationId)).count();
    }

    /** BR-02, 03, 04, 05, 10, 11, 12. Throws a 400 with the message the form should show. */
    private void validate(Room room, Requests.ReservationBody b, String userId, String excludeReservationId) {
        if (b == null) throw ApiException.badRequest("Reservation details are required.");
        if (!room.isActive) throw ApiException.badRequest("This room is inactive and cannot be requested.");
        long s = toMillis(b.date(), b.startTime());
        long e = toMillis(b.date(), b.endTime());
        if (e <= s) throw ApiException.badRequest("End time must be later than start time.");

        int sMin = minutes(b.startTime());
        int eMin = minutes(b.endTime());
        if (sMin % 30 != 0 || eMin % 30 != 0) throw ApiException.badRequest("Times must be in 30-minute steps.");
        if (sMin < minutes(room.openTime) || eMin > minutes(room.closeTime)) {
            throw ApiException.badRequest("Time must fall within the room's operating hours ("
                    + formatRange(room.openTime, room.closeTime) + ").");
        }
        if (e - s > MAX_DURATION_HOURS * HOUR) {
            throw ApiException.badRequest("A single reservation may not exceed " + MAX_DURATION_HOURS + " hours.");
        }
        long now = System.currentTimeMillis();
        if (s < now) throw ApiException.badRequest("The reservation date cannot be in the past.");
        if (s < now + MIN_ADVANCE_HOURS * HOUR) {
            throw ApiException.badRequest("Requests must be made at least " + MIN_ADVANCE_HOURS + " hours ahead.");
        }
        if (s > now + MAX_ADVANCE_DAYS * DAY) {
            throw ApiException.badRequest("Requests may be made at most " + MAX_ADVANCE_DAYS + " days ahead.");
        }
        int attendees = b.attendees() == null ? 0 : b.attendees();
        if (attendees < 1) throw ApiException.badRequest("Enter at least 1 attendee.");
        if (attendees > room.capacity) {
            throw ApiException.badRequest("Attendees exceed the room capacity (" + room.capacity + ").");
        }
        if (clean(b.purpose()).length() < 10) throw ApiException.badRequest("Purpose must be at least 10 characters.");
        if (pendingCount(userId, excludeReservationId) >= MAX_PENDING) {
            throw ApiException.badRequest("You already have " + MAX_PENDING
                    + " pending requests. Wait for a decision or cancel one.");
        }
    }

    /** Live conflict check for the request form (never throws for rule problems: returns ok=false + message). */
    public synchronized CheckResult check(User user, Requests.ReservationBody b) {
        return check(user, b, null);
    }

    public synchronized CheckResult check(User user, Requests.ReservationBody b, String excludeReservationId) {
        requireRequesterRole(user);
        if (b == null) throw ApiException.badRequest("Reservation details are required.");
        if (excludeReservationId != null && !excludeReservationId.isBlank()) {
            Reservation existing = reservation(excludeReservationId);
            if (!existing.requesterId.equals(user.uid)) {
                throw ApiException.forbidden("You can only check changes to your own reservation requests.");
            }
            if (!"PENDING".equals(existing.status)) {
                throw ApiException.conflict("Only pending reservation requests can be edited.");
            }
        } else {
            excludeReservationId = null;
        }
        Room room = room(b.roomId());
        try {
            validate(room, b, user.uid, excludeReservationId);
        } catch (ApiException e) {
            return new CheckResult(false, e.getMessage(), null, List.of());
        }
        return conflictResult(room, b);
    }

    private CheckResult conflictResult(Room room, Requests.ReservationBody b) {
        long s = toMillis(b.date(), b.startTime());
        long e = toMillis(b.date(), b.endTime());
        Block block = blockConflict(room.roomId, s, e);
        Reservation clash = block == null ? approvedConflict(room.roomId, s, e, null) : null;
        if (block == null && clash == null) return new CheckResult(true, "This room is free at that time.", null, List.of());

        List<RoomView> alternatives = suggest(room, b.date(), b.startTime(), b.endTime(), b.attendees(),
                b.equipment() == null ? List.of() : b.equipment());
        if (block != null) {
            return new CheckResult(false, "This room is blocked on that day (" + block.reason + ").", null, alternatives);
        }
        String next = TimeUtil.roundUp30(minutes(clash.endTime) + room.bufferMinutes);
        String msg = clash.organization + " has this room " + formatRange(clash.startTime, clash.endTime)
                + " (a " + room.bufferMinutes + "-minute gap is kept between reservations). Earliest start after it: "
                + TimeUtil.format12(next) + ".";
        return new CheckResult(false, msg, next, alternatives);
    }

    public synchronized Reservation create(User user, Requests.ReservationBody b) {
        requireRequesterRole(user);
        if (b == null) throw ApiException.badRequest("Reservation details are required.");
        Room room = room(b.roomId());
        validate(room, b, user.uid, null);
        CheckResult c = conflictResult(room, b);
        if (!c.ok()) throw ApiException.conflict(c.message());

        Reservation r = new Reservation();
        r.reservationId = newId("res");
        r.roomId = room.roomId;
        r.roomName = room.name;
        r.requesterId = user.uid;
        r.requesterName = user.fullName();
        r.organization = clean(b.organization()).isEmpty() ? user.organization : b.organization().trim();
        r.date = b.date();
        r.startTime = b.startTime();
        r.endTime = b.endTime();
        r.startMillis = toMillis(b.date(), b.startTime());
        r.endMillis = toMillis(b.date(), b.endTime());
        r.purpose = b.purpose().trim();
        r.equipmentNeeded = b.equipment() == null ? List.of() : List.copyOf(b.equipment());
        r.attendees = b.attendees();
        r.status = "PENDING";
        r.createdAt = System.currentTimeMillis();
        r.updatedAt = r.createdAt;
        reservations.add(r);

        pushNotice(user.uid, "Request submitted", room.name + " on " + formatDate(r.date) + " is waiting for approval.", r.reservationId);
        adminIds().forEach(a -> pushNotice(a, "New reservation request",
                user.fullName() + " requested " + room.name + " on " + formatDate(r.date) + ".", r.reservationId));
        return r;
    }

    /** Updates a request without changing its identity, owner, status, or creation time. */
    public synchronized Reservation updatePending(String id, User user, Requests.ReservationBody b) {
        requireRequesterRole(user);
        if (b == null) throw ApiException.badRequest("Reservation details are required.");
        Reservation reservation = reservation(id);
        if (!reservation.requesterId.equals(user.uid)) {
            throw ApiException.forbidden("You can only edit your own reservation requests.");
        }
        if (!"PENDING".equals(reservation.status)) {
            throw ApiException.conflict("Only pending reservation requests can be edited.");
        }

        Room room = room(b.roomId());
        validate(room, b, user.uid, id);
        CheckResult result = conflictResult(room, b);
        if (!result.ok()) throw ApiException.conflict(result.message());

        reservation.roomId = room.roomId;
        reservation.roomName = room.name;
        reservation.organization = clean(b.organization()).isEmpty() ? user.organization : b.organization().trim();
        reservation.date = b.date();
        reservation.startTime = b.startTime();
        reservation.endTime = b.endTime();
        reservation.startMillis = toMillis(b.date(), b.startTime());
        reservation.endMillis = toMillis(b.date(), b.endTime());
        reservation.purpose = b.purpose().trim();
        reservation.equipmentNeeded = b.equipment() == null ? List.of() : List.copyOf(b.equipment());
        reservation.attendees = b.attendees();
        reservation.updatedAt = System.currentTimeMillis();
        return reservation;
    }

    private void requireRequesterRole(User user) {
        if (!"STUDENT".equals(user.role) && !"FACULTY".equals(user.role)) {
            throw ApiException.forbidden("Only student and faculty accounts can request or edit reservations.");
        }
    }

    // ----------------------------------------------------------------- listings
    public synchronized List<Reservation> mine(User user) {
        refreshStatuses();
        return reservations.stream().filter(r -> r.requesterId.equals(user.uid))
                .sorted(Comparator.comparingLong((Reservation r) -> r.startMillis).reversed()).toList();
    }

    public synchronized Reservation getFor(User user, String id) {
        Reservation r = reservation(id);
        if (!"ADMIN".equals(user.role) && !r.requesterId.equals(user.uid)) {
            throw ApiException.forbidden("You can only view your own reservations.");
        }
        return r;
    }

    public synchronized List<Reservation> adminList(String status, String roomId, String date) {
        refreshStatuses();
        return reservations.stream()
                .filter(r -> (status == null || status.isBlank() || status.equalsIgnoreCase("ALL") || r.status.equalsIgnoreCase(status))
                        && (roomId == null || roomId.isBlank() || r.roomId.equals(roomId))
                        && (date == null || date.isBlank() || r.date.equals(date)))
                .sorted(Comparator.comparingLong(r -> r.startMillis)).toList();
    }

    /** Detail + conflict-check result for the admin review screen. */
    public synchronized ReviewView review(String id) {
        refreshStatuses();
        Reservation r = reservation(id);
        Room room = room(r.roomId);
        boolean ok = true;
        String text = "";
        List<Reservation> others = List.of();
        if ("PENDING".equals(r.status)) {
            Block block = blockConflict(r.roomId, r.startMillis, r.endMillis);
            Reservation clash = approvedConflict(r.roomId, r.startMillis, r.endMillis, r.reservationId);
            if (block != null) {
                ok = false;
                text = "Blocked date: " + block.reason + ". This request cannot be approved.";
            } else if (clash != null) {
                ok = false;
                text = "Clashes with an approved reservation by " + clash.organization + " ("
                        + formatRange(clash.startTime, clash.endTime) + "). This request cannot be approved.";
            } else {
                text = "No clash with approved bookings. Checked approved reservations, blocked dates and the "
                        + room.bufferMinutes + "-minute gap.";
            }
            others = overlappingPendingOf(r);
        }
        return new ReviewView(r, room, ok, text, others);
    }

    // ------------------------------------------------------- admin decisions
    /** BR-01, 06, 07, 08: re-check the conflict, lock the slot, auto-reject overlapping pending requests. */
    public synchronized Reservation approve(String id, String remarks, User admin) {
        Reservation r = reservation(id);
        if (!"PENDING".equals(r.status)) throw ApiException.conflict("Only pending requests can be approved.");
        Room room = room(r.roomId);
        if (!room.isActive) throw ApiException.conflict("This room is inactive.");

        Block block = blockConflict(r.roomId, r.startMillis, r.endMillis);
        if (block != null) throw ApiException.conflict("The room is blocked at that time (" + block.reason + ").");
        Reservation clash = approvedConflict(r.roomId, r.startMillis, r.endMillis, r.reservationId);
        if (clash != null) {
            throw ApiException.conflict("Conflicts with an approved reservation by " + clash.organization + " ("
                    + formatRange(clash.startTime, clash.endTime) + ", " + room.bufferMinutes + "-minute gap included).");
        }

        r.status = "APPROVED";
        r.adminRemarks = clean(remarks);
        r.reviewedBy = admin.uid;
        r.updatedAt = System.currentTimeMillis();
        pushNotice(r.requesterId, "Reservation approved", r.roomName + " on " + formatDate(r.date) + ", "
                + formatRange(r.startTime, r.endTime) + "." + (r.adminRemarks.isEmpty() ? "" : " Remarks: " + r.adminRemarks),
                r.reservationId);

        for (Reservation o : overlappingPendingOf(r)) { // BR-08
            o.status = "REJECTED";
            o.adminRemarks = "Slot no longer available";
            o.reviewedBy = admin.uid;
            o.updatedAt = System.currentTimeMillis();
            pushNotice(o.requesterId, "Reservation rejected",
                    o.roomName + " on " + formatDate(o.date) + ": Slot no longer available.", o.reservationId);
        }
        return r;
    }

    public synchronized Reservation reject(String id, String remarks, User admin) {
        if (clean(remarks).isEmpty()) throw ApiException.badRequest("Remarks are required when rejecting a request."); // BR-07
        Reservation r = reservation(id);
        if (!"PENDING".equals(r.status)) throw ApiException.conflict("Only pending requests can be rejected.");
        r.status = "REJECTED";
        r.adminRemarks = remarks.trim();
        r.reviewedBy = admin.uid;
        r.updatedAt = System.currentTimeMillis();
        pushNotice(r.requesterId, "Reservation rejected",
                r.roomName + " on " + formatDate(r.date) + ". Reason: " + r.adminRemarks, r.reservationId);
        return r;
    }

    /** BR-09: owners cancel their own reservation before it starts; an admin must give a reason. */
    public synchronized Reservation cancel(String id, User by, String reason) {
        Reservation r = reservation(id);
        boolean isAdmin = "ADMIN".equals(by.role);
        if (!isAdmin && !r.requesterId.equals(by.uid)) throw ApiException.forbidden("You can only cancel your own reservations.");
        if (!"PENDING".equals(r.status) && !"APPROVED".equals(r.status)) {
            throw ApiException.conflict("This reservation can no longer be cancelled.");
        }
        if (System.currentTimeMillis() >= r.startMillis) {
            throw ApiException.conflict("A reservation that has started cannot be cancelled.");
        }
        if (isAdmin && clean(reason).isEmpty()) throw ApiException.badRequest("A reason is required to cancel a reservation.");

        r.status = "CANCELLED";
        if (isAdmin) {
            r.adminRemarks = reason.trim();
            r.reviewedBy = by.uid;
        }
        r.updatedAt = System.currentTimeMillis();
        if (isAdmin) {
            pushNotice(r.requesterId, "Reservation cancelled", r.roomName + " on " + formatDate(r.date)
                    + " was cancelled by the administrator. Reason: " + r.adminRemarks, r.reservationId);
        } else {
            adminIds().forEach(a -> pushNotice(a, "Reservation cancelled",
                    r.requesterName + " cancelled " + r.roomName + " on " + formatDate(r.date) + ".", r.reservationId));
        }
        return r;
    }

    /** Approved reservations whose end time has passed become Completed (BR-06). */
    private void refreshStatuses() {
        long now = System.currentTimeMillis();
        reservations.stream().filter(r -> "APPROVED".equals(r.status) && r.endMillis < now)
                .forEach(r -> r.status = "COMPLETED");
    }

    // --------------------------------------------------- rooms and blocks (FR-10)
    public synchronized Room addRoom(Requests.NewRoom req) {
        if (clean(req.name()).isEmpty() || clean(req.building()).isEmpty()) {
            throw ApiException.badRequest("Room name and building are required.");
        }
        if (req.capacity() == null || req.capacity() < 1) throw ApiException.badRequest("Capacity must be at least 1.");
        String type = clean(req.type()).toUpperCase(Locale.ROOT);
        if (!List.of("CLASSROOM", "MEETING", "ACTIVITY").contains(type)) {
            throw ApiException.badRequest("Room type must be CLASSROOM, MEETING or ACTIVITY.");
        }
        Room r = new Room();
        r.roomId = newId("r");
        r.name = req.name().trim();
        r.building = req.building().trim();
        r.type = type;
        r.capacity = req.capacity();
        r.equipment = List.of("Whiteboard");
        rooms.add(r);
        return r;
    }

    public synchronized Room setRoomActive(String roomId, boolean active) {
        Room r = room(roomId);
        r.isActive = active;
        return r;
    }

    public synchronized Block blockWholeDay(String roomId, String date, String reason, User admin) {
        Room room = room(roomId);
        TimeUtil.parseDate(date);
        if (clean(reason).isEmpty()) throw ApiException.badRequest("A reason is required, for example Maintenance.");
        Block b = new Block();
        b.blockId = newId("blk");
        b.roomId = roomId;
        b.date = date;
        b.startTime = room.openTime;
        b.endTime = room.closeTime;
        b.reason = reason.trim();
        b.createdBy = admin.uid;
        blocks.add(b);
        return b;
    }

    // ------------------------------------------------------------- initial room catalog
    private void seedRooms() {
        addSeedRoom("r301", "Room 301 - CCS Lab", "Main Building", "3rd Floor", "CLASSROOM", 40, List.of("Projector", "Whiteboard"), "Computer lab with 40 workstations.");
        addSeedRoom("r302", "Room 302", "Main Building", "3rd Floor", "CLASSROOM", 35, List.of("Projector", "Whiteboard"), "");
        addSeedRoom("r305", "Room 305", "Main Building", "3rd Floor", "CLASSROOM", 45, List.of("Projector", "Whiteboard", "Microphone"), "");
        addSeedRoom("mrA", "Meeting Room A", "Main Building", "2nd Floor", "MEETING", 12, List.of("Projector", "Whiteboard"), "");
        addSeedRoom("mrB", "Meeting Room B", "Annex Building", "1st Floor", "MEETING", 20, List.of("Projector", "Whiteboard"), "");
        addSeedRoom("hall", "Activity Hall", "Student Center", "Ground Floor", "ACTIVITY", 120, List.of("Projector", "Microphone"), "");
    }

    private void addSeedRoom(String id, String name, String building, String floor, String type, int capacity,
                             List<String> equipment, String description) {
        Room r = new Room();
        r.roomId = id;
        r.name = name;
        r.building = building;
        r.floor = floor;
        r.type = type;
        r.capacity = capacity;
        r.equipment = equipment;
        r.description = description;
        rooms.add(r);
    }

}
