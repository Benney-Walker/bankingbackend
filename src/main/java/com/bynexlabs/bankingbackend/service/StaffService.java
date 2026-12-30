package com.bynexlabs.bankingbackend.service;

import java.util.*;
import java.security.SecureRandom;
import com.bynexlabs.bankingbackend.config.RabbitMQConfig;
import com.bynexlabs.bankingbackend.DTO.rabbitMQ.StaffSmsEvent;
import com.bynexlabs.bankingbackend.DTO.staff.StaffDetails;
import com.bynexlabs.bankingbackend.DTO.staff.StaffResponse;
import com.bynexlabs.bankingbackend.DTO.staff.StaffRolesRequest;
import com.bynexlabs.bankingbackend.DTO.staff.StaffUpdateRequest;
import com.bynexlabs.bankingbackend.Repository.BranchRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRepo;
import com.bynexlabs.bankingbackend.Repository.StaffRolesRepo;
import com.bynexlabs.bankingbackend.exception.BadRequestException;
import com.bynexlabs.bankingbackend.exception.ConflictException;
import com.bynexlabs.bankingbackend.Utility.IdGenerator;
import com.bynexlabs.bankingbackend.Utility.PhoneNumberRules;
import com.bynexlabs.bankingbackend.exception.ResourceNotFoundException;
import com.bynexlabs.bankingbackend.constant.AuditAction;
import com.bynexlabs.bankingbackend.constant.AuditTargetType;
import com.bynexlabs.bankingbackend.constant.ErrorCode;
import com.bynexlabs.bankingbackend.constant.Gender;
import com.bynexlabs.bankingbackend.constant.Id_Type;
import com.bynexlabs.bankingbackend.constant.Roles;
import com.bynexlabs.bankingbackend.constant.SessionEndReason;
import com.bynexlabs.bankingbackend.constant.StaffStatus;
import com.bynexlabs.bankingbackend.exception.UnauthorizedException;
import com.bynexlabs.bankingbackend.interfaces.SmsInterface;
import com.bynexlabs.bankingbackend.models.Branch;
import com.bynexlabs.bankingbackend.models.Staff;
import com.bynexlabs.bankingbackend.models.StaffRoles;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StaffService {

    private final StaffRepo staffRepo;

    private final StaffRolesRepo staffRolesRepo;

    private final IdGenerator idGenerator;

    private final BCryptPasswordEncoder bCryptPasswordEncoder;

    private final AuditLogService auditLogService;

    private final BranchRepo branchRepo;

    private final SessionService sessionService;

    private final OutboxService outboxService;

    private final LookUpService lookUpService;

    /** The password reset website's page (owner decision 2026-11-28), linked from the welcome SMS. */
    @Value("${app.password-reset-url}")
    String passwordResetUrl;

    private static final SecureRandom PASSWORD_RANDOM = new SecureRandom();

    // Upper bound on the staff list page size, so one request can't pull the whole table.
    static final int MAX_PAGE_SIZE = 100;

    public Staff getStaffDetails(String staffId){
        return staffRepo.findByStaffId(staffId).orElse(null);
    }

    // Didn't apply pagination here. It's a deliberate action
    // Will be applied later
    @Transactional(readOnly = true)
    public List<StaffResponse> listStaff(Staff activeStaff) {
        List<Roles> roles = activeStaff.getRoles().stream().map(
                StaffRoles::getRole
        ).toList();

        if (roles.contains(Roles.AGENT)) {
            List<Staff> staffList = staffRepo.findByBranch_Id(activeStaff.getBranch().getId());
            return staffList.stream().map(StaffResponse::from).collect(Collectors.toList());
        }

        return staffRepo.findAll().stream().map(StaffResponse::from).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public StaffResponse getStaff(String staffId) {
        return StaffResponse.from(findStaffOrThrow(staffId));
    }

    @Transactional
    public StaffResponse updateStaffProfile(String staffId, StaffUpdateRequest request) {
        Staff staff = findStaffOrThrow(staffId);
        LocalDate dob = parseDateOfBirth(request.getDateOfBirth());
        validatePhoneNumber(request.getPhoneNumber());

        // Same duplicate rules as add-staff, ignoring the staff member being edited.
        if (staffRepo.existsByFirstNameAndLastNameAndDateOfBirthAndStaffIdNot(
                request.getFirstName(), request.getLastName(), dob, staffId)) {
            throw new ConflictException(ErrorCode.STAFF_ALREADY_EXISTS, "Staff already exist");
        }
        if (staffRepo.existsByPhoneNumberAndStaffIdNot(request.getPhoneNumber(), staffId)) {
            throw new ConflictException(ErrorCode.STAFF_PHONE_TAKEN, "Phone number already exist");
        }
        if (staffRepo.existsByEmailAndStaffIdNot(request.getEmail(), staffId)) {
            throw new ConflictException(ErrorCode.STAFF_EMAIL_TAKEN, "Email already exist");
        }

        // Field names only: the audit log records what changed, not the personal details themselves.
        String newMiddleName = request.getMiddleName() == null ? " " : request.getMiddleName();
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(staff.getFirstName(), request.getFirstName())) changed.add("firstName");
        if (!Objects.equals(staff.getMiddleName(), newMiddleName)) changed.add("middleName");
        if (!Objects.equals(staff.getLastName(), request.getLastName())) changed.add("lastName");
        if (!Objects.equals(staff.getDateOfBirth(), dob)) changed.add("dateOfBirth");
        if (!Objects.equals(staff.getPhoneNumber(), request.getPhoneNumber())) changed.add("phoneNumber");
        if (!Objects.equals(staff.getEmail(), request.getEmail())) changed.add("email");
        if (!Objects.equals(staff.getResidentialAddress(), request.getResidentialAddress())) changed.add("residentialAddress");

        staff.setFirstName(request.getFirstName());
        staff.setMiddleName(newMiddleName);
        staff.setLastName(request.getLastName());
        staff.setDateOfBirth(dob);
        staff.setPhoneNumber(request.getPhoneNumber());
        staff.setEmail(request.getEmail());
        staff.setResidentialAddress(request.getResidentialAddress());
        staff.setUpdatedAt(LocalDateTime.now());

        Staff saved = staffRepo.save(staff);
        if (!changed.isEmpty()) {
            auditLogService.record(AuditAction.STAFF_PROFILE_UPDATED, AuditTargetType.STAFF, staffId,
                    "Changed: " + String.join(", ", changed));
        }
        return StaffResponse.from(saved);
    }

    /**
     * Replaces the staff member's roles with the requested set. Only the difference is written,
     * so unchanged roles keep their rows. JwtAuthenticationFilter reads roles from the database,
     * so the change applies to the staff member's next request.
     */
    @Transactional
    public StaffResponse updateStaffRoles(String staffId, StaffRolesRequest request, String actingStaffId) {
        Staff staff = findStaffOrThrow(staffId);
        Set<Roles> requested = EnumSet.noneOf(Roles.class);
        requested.addAll(parseRoles(request.getRoles()));
        requireValidRoleCombination(requested);

        List<StaffRoles> currentRoles = staff.getRoles() == null ? new ArrayList<>() : staff.getRoles();
        Set<Roles> before = EnumSet.noneOf(Roles.class);
        currentRoles.stream().map(StaffRoles::getRole).forEach(before::add);
        // Becoming the agent of a branch that already has an active one isn't allowed.
        if (requested.contains(Roles.AGENT) && !before.contains(Roles.AGENT)
                && staff.getStaffStatus() == StaffStatus.ACTIVE) {
            requireNoOtherActiveAgent(staff.getBranch().getId(), staffId);
        }
        boolean losesAdministrator = currentRoles.stream().anyMatch(r -> r.getRole() == Roles.MANAGER)
                && !requested.contains(Roles.MANAGER);
        if (losesAdministrator) {
            if (staffId.equals(actingStaffId)) {
                throw new ConflictException(ErrorCode.CANNOT_REMOVE_OWN_MANAGER_ROLE,
                        "You cannot remove your own MANAGER role");
            }
            if (staff.getStaffStatus() == StaffStatus.ACTIVE) {
                requireAnotherActiveAdministrator(staffId);
            }
        }

        List<StaffRoles> removed = currentRoles.stream()
                .filter(r -> !requested.contains(r.getRole()))
                .toList();
        Set<Roles> kept = EnumSet.noneOf(Roles.class);
        currentRoles.stream().map(StaffRoles::getRole).filter(requested::contains).forEach(kept::add);
        List<Roles> added = requested.stream().filter(role -> !kept.contains(role)).toList();

        staffRolesRepo.deleteAll(removed);
        currentRoles.removeAll(removed);
        List<StaffRoles> addedRows = buildStaffRoles(staff, added);
        staffRolesRepo.saveAll(addedRows);
        currentRoles.addAll(addedRows);
        staff.setRoles(currentRoles);

        staff.setUpdatedAt(LocalDateTime.now());
        staffRepo.save(staff);
        if (!before.equals(requested)) {
            auditLogService.record(AuditAction.STAFF_ROLES_CHANGED, AuditTargetType.STAFF, staffId,
                    "Roles " + before + " -> " + requested);
            // Owner decision 2026-11-15: a role change signs the staff member out everywhere.
            sessionService.endAllSessions(staff.getId(), SessionEndReason.ROLES_CHANGED);
        }
        return StaffResponse.from(staff);
    }

    /** Takes effect immediately: JwtAuthenticationFilter rejects inactive staff on every request, and their sessions are ended. */
    @Transactional
    public StaffResponse deactivateStaff(String staffId, String actingStaffId) {
        Staff staff = findStaffOrThrow(staffId);
        if (staffId.equals(actingStaffId)) {
            throw new ConflictException(ErrorCode.CANNOT_DEACTIVATE_SELF, "You cannot deactivate your own account");
        }
        if (staff.getStaffStatus() == StaffStatus.INACTIVE) {
            return StaffResponse.from(staff);
        }
        boolean isAdministrator = staff.getRoles() != null
                && staff.getRoles().stream().anyMatch(r -> r.getRole() == Roles.MANAGER);
        if (isAdministrator) {
            requireAnotherActiveAdministrator(staffId);
        }

        staff.setStaffStatus(StaffStatus.INACTIVE);
        staff.setUpdatedAt(LocalDateTime.now());
        staffRepo.save(staff);
        auditLogService.record(AuditAction.STAFF_DEACTIVATED, AuditTargetType.STAFF, staffId, null);
        // Owner decision 2026-11-15: revoke stored sessions too, so reactivation doesn't revive them.
        sessionService.endAllSessions(staff.getId(), SessionEndReason.DEACTIVATED);
        return StaffResponse.from(staff);
    }

    @Transactional
    public StaffResponse reactivateStaff(String staffId) {
        Staff staff = findStaffOrThrow(staffId);
        if (staff.getStaffStatus() != StaffStatus.ACTIVE) {
            // An agent can't come back while another agent is active in the same branch.
            if (hasRole(staff, Roles.AGENT)) {
                requireNoOtherActiveAgent(staff.getBranch().getId(), staffId);
            }
            staff.setStaffStatus(StaffStatus.ACTIVE);
            staff.setUpdatedAt(LocalDateTime.now());
            staffRepo.save(staff);
            auditLogService.record(AuditAction.STAFF_REACTIVATED, AuditTargetType.STAFF, staffId, null);
        }
        return StaffResponse.from(staff);
    }

    // Owner decision: the credit union must never be left without an active administrator,
    // otherwise nobody could manage staff any more.
    private void requireAnotherActiveAdministrator(String staffId) {
        long others = staffRolesRepo.countOtherStaffWithRoleAndStatus(Roles.MANAGER, StaffStatus.ACTIVE, staffId);
        if (others == 0) {
            throw new ConflictException(ErrorCode.LAST_ACTIVE_MANAGER, "At least one active MANAGER is required");
        }
    }

    // Owner rule (2026-11-14): collectors are staff accounts with only the COLLECTOR role; it
    // can't be combined with ADMINISTRATOR or AGENT.
    static void requireValidRoleCombination(Collection<Roles> roles) {
        if (roles.contains(Roles.COLLECTOR) && roles.size() > 1) {
            throw new BadRequestException(ErrorCode.COLLECTOR_ROLE_EXCLUSIVE,
                    "COLLECTOR can't be combined with other roles");
        }
    }

    // Owner rule (2026-11-14): a branch has at most one active agent (any number of collectors).
    // Locks the branch row first so two concurrent changes can't both pass the check.
    private void requireNoOtherActiveAgent(UUID branchId, String staffId) {
        Branch branch = branchRepo.lockById(branchId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.BRANCH_NOT_FOUND, "Branch not found"));
        long agents = staffRolesRepo.countOtherStaffInBranchWithRoleAndStatus(
                Roles.AGENT, StaffStatus.ACTIVE, branch.getId(), staffId);
        if (agents > 0) {
            throw new ConflictException(ErrorCode.BRANCH_HAS_ACTIVE_AGENT,
                    "Branch " + branch.getName() + " already has an active agent");
        }
    }

    private static boolean hasRole(Staff staff, Roles role) {
        return staff.getRoles() != null && staff.getRoles().stream().anyMatch(r -> r.getRole() == role);
    }

    @Transactional
    public StaffResponse addNewStaff(StaffDetails staffDetails){
        // Validate the input before touching the database or consuming a staff ID.
        LocalDate dob = parseDateOfBirth(staffDetails.getDateOfBirth());
        validatePhoneNumber(staffDetails.getPhoneNumber());
        List<Roles> roles = parseRoles(staffDetails.getRoles());
        requireValidRoleCombination(roles);

        Staff staff = saveNewStaff(staffDetails, dob, roles, null);
        auditLogService.record(AuditAction.STAFF_CREATED, AuditTargetType.STAFF, staff.getStaffId(), "Roles " + roles);
        return StaffResponse.from(staff);
    }

    /**
     * The organization's first administrator, sent by the company site through the one-time
     * provisioning endpoint (owner decisions 2026-12-04). Created like any new staff member:
     * a random password nobody sees, and the welcome SMS with the reset link to set their own.
     * Joins the provisioning transaction, which has already checked that no administrator exists.
     *
     * @return the new administrator's staff ID
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String provisionManager(StaffDetails info, Gender gender) {

        LocalDate dob = parseDateOfBirth(info.getDateOfBirth());

        validatePhoneNumber(info.getPhoneNumber());

        List<Roles> roles = List.of(Roles.MANAGER);

        Staff staff = saveNewStaff(info, dob, roles, gender);
        auditLogService.recordSystem(AuditAction.FIRST_ADMINISTRATOR_PROVISIONED, AuditTargetType.STAFF,
                staff.getStaffId(), "Provisioned by the company site, roles " + roles);
        return staff.getStaffId();
    }

    // Shared by add-staff and first-administrator provisioning: duplicate checks, the branch and
    // agent rules, the staff row with its roles, and the welcome SMS. The caller audits.
    private Staff saveNewStaff(StaffDetails info, LocalDate dob, List<Roles> roles, Gender gender) {
        if (staffRepo.existsByFirstNameAndLastNameAndDateOfBirth(
                        info.getFirstName(), info.getLastName(), dob)) {
            throw new ConflictException(ErrorCode.STAFF_ALREADY_EXISTS, "Staff already exist");
        }

        if (staffRepo.existsByPhoneNumber(info.getPhoneNumber())) {
            throw new ConflictException(ErrorCode.STAFF_PHONE_TAKEN, "Phone number already exist");
        }

        if (staffRepo.existsByEmail(info.getEmail())) {
            throw new ConflictException(ErrorCode.STAFF_EMAIL_TAKEN, "Email already exist");
        }

        Branch branch = lookUpService.getBranchDetails(info.getBranchId());
        if (roles.contains(Roles.AGENT)) {
            // A new staff member has no ID yet, so no existing staff is excluded.
            requireNoOtherActiveAgent(branch.getId(), "");
        }

        String newStaffId = idGenerator.generateId(Id_Type.STAFF_ID);
        // Owner decision 2026-11-15: a random password nobody sees or receives. The staff member
        // can't sign in until they set their own through password reset.
        String hashedPassword = bCryptPasswordEncoder.encode(randomPassword());

        Staff staff = Staff.builder()
                .staffId(newStaffId)
                .firstName(info.getFirstName().toUpperCase(Locale.ROOT))
                .middleName(info.getMiddleName() == null ? " " :info.getMiddleName().toUpperCase(Locale.ROOT))
                .lastName(info.getLastName().toUpperCase(Locale.ROOT))
                .dateOfBirth(dob)
                .phoneNumber(info.getPhoneNumber())
                .email(info.getEmail())
                .password(hashedPassword)
                .residentialAddress(info.getResidentialAddress())
                .gender(gender)
                .staffStatus(StaffStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .branch(branch)
                .build();
        staffRepo.save(staff);

        saveStaffRoles(staff, roles);

        // Owner decision 2026-11-15: text the new staff member their staff ID. Queued in this
        // transaction and sent after it commits (retried, dead-lettered after 3 failures).
        outboxService.enqueue(RabbitMQConfig.EXCHANGE_NAME, RabbitMQConfig.STAFF_SMS_ROUTING_KEY,
                StaffSmsEvent.builder()
                        .staffId(newStaffId)
                        .phoneNumber(staff.getPhoneNumber())
                        .message(welcomeSms(staff.getFirstName(), branch.getName(), newStaffId,
                                passwordResetLink(passwordResetUrl, newStaffId)))
                        .build());
        return staff;
    }

    // Owner-chosen wording, 2026-11-15; the reset link replaced "through password reset" on
    // 2026-11-24. Since 2026-11-28 it points at the separate password reset website, and since
    // 2026-12-30 it opens "Dear" like every SMS.
    static String welcomeSms(String firstName, String branchName, String staffId, String resetLink) {
        return SmsInterface.dear(firstName, "You've been added as staff at " + branchName.trim()
                + " branch. Your staff ID is " + staffId
                + ". Set your password at " + resetLink + " before you sign in.");
    }

    /**
     * The password reset website's page with the staff ID filled in: PASSWORD_RESET_URL plus
     * ?staffId=<id> (or &staffId= when the URL already has a query).
     */
    static String passwordResetLink(String resetUrl, String staffId) {
        return resetUrl + (resetUrl.contains("?") ? "&" : "?") + "staffId=" + staffId;
    }

    // 32 random bytes (256 bits) as 43 URL-safe characters, within BCrypt's 72-byte limit.
    private static String randomPassword() {
        byte[] bytes = new byte[32];
        PASSWORD_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // --------------------HELPERS------------------------

    @Transactional(readOnly = true)
    public List<GrantedAuthority> getStaffRoles(String staffId, Instant tokenIssuedAt) {
        Staff staff = staffRepo.findByStaffId(staffId).orElse(null);
        if (staff == null || staff.getStaffStatus() != StaffStatus.ACTIVE) {
            throw new UnauthorizedException(ErrorCode.STAFF_NOT_FOUND_OR_INACTIVE,
                    "Staff account inactive or not found");
        }
        // Sessions ended after this token was issued (SessionService): refuse it at once.
        Instant cutoff = staff.getSessionsValidAfter();
        if (cutoff != null && (tokenIssuedAt == null || tokenIssuedAt.isBefore(cutoff))) {
            throw new UnauthorizedException(ErrorCode.SESSION_ENDED, "Session has ended");
        }

        return staff.getRoles().stream().map(
                role -> new SimpleGrantedAuthority(role.getRole().name())
        ).collect(Collectors.toUnmodifiableList());
    }

    private List<Roles> parseRoles(List<String> requestedRoles) {
        List<Roles> roles = new ArrayList<>();
        for (String requested : requestedRoles) {
            try {
                roles.add(Roles.valueOf(requested.toUpperCase()));
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new BadRequestException(ErrorCode.INVALID_ROLE, "Invalid role: " + requested
                        + ". Allowed roles: " + Arrays.toString(Roles.values()));
            }
        }
        return roles;
    }

    private void saveStaffRoles(Staff staff, List<Roles> roles) {
        List<StaffRoles> staffRoles = buildStaffRoles(staff, roles);
        staffRolesRepo.saveAll(staffRoles);
        // The roles are saved from their own side, so the new staff record learns them here; the
        // create answer shows them.
        staff.setRoles(staffRoles);
    }

    private List<StaffRoles> buildStaffRoles(Staff staff, List<Roles> roles) {
        List<StaffRoles> staffRoles = new ArrayList<>();
        for (Roles role : roles) {
            StaffRoles newRole = new StaffRoles();
            newRole.setStaff(staff);
            newRole.setRole(role);
            staffRoles.add(newRole);
        }
        return staffRoles;
    }

    private Staff findStaffOrThrow(String staffId) {
        return staffRepo.findByStaffId(staffId)
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.STAFF_NOT_FOUND, "Staff not found"));
    }

    private LocalDate parseDateOfBirth(String dateOfBirth) {
        try {
            return LocalDate.parse(dateOfBirth, DateTimeFormatter.ISO_DATE);
        } catch (DateTimeParseException e) {
            throw new BadRequestException(ErrorCode.INVALID_DATE_OF_BIRTH,
                    "Invalid date of birth; expected yyyy-MM-dd");
        }
    }

    private void validatePhoneNumber(String phoneNumber) {
        PhoneNumberRules.requireLocalFormat(phoneNumber);
    }
}
