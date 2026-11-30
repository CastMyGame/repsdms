package com.reps.demogcloud.services;

import com.reps.demogcloud.data.*;
import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import com.reps.demogcloud.models.school.School;
import com.reps.demogcloud.security.models.UserRepository;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.access.AccessDeniedException;

/** Read-only legacy template evidence. Current creator membership never supplies a missing stored owner. */
final class LegacyTemplateIdentity {
    private LegacyTemplateIdentity() {}

    static boolean global(AssignmentTemplate t) {
        return t != null && t.getTenantSchoolId() == null && t.isCreatedBySystem()
                && empty(t.getCreatedByUserId()) && empty(t.getSchoolId())
                && t.getScope() == AssignmentTemplate.Scope.SYSTEM_DEFAULT;
    }

    static School reference(SchoolRepository schools, String owner, String reference) {
        School school;
        if (owner != null) {
            if (!valid(owner)) throw denied();
            school = schools.findById(owner).orElseThrow(LegacyTemplateIdentity::denied);
            if (reference != null) {
                if (!valid(reference)) throw denied();
                // A real ID cannot be reinterpreted as a label to excuse a conflicting owner.
                var explicit = schools.findById(reference);
                if (explicit.isPresent() ? !owner.equals(explicit.get().getSchoolIdNumber())
                        : !reference.equals(owner) && !reference.equalsIgnoreCase(school.getSchoolName())) throw denied();
            }
        } else {
            if (!valid(reference)) throw denied();
            school = schools.findById(reference).orElseGet(() -> schools.findBySchoolNameIgnoreCase(reference)
                    .orElseThrow(LegacyTemplateIdentity::denied));
        }
        if (!LegacySchoolIdentity.matches(schools, school, school)
                || owner != null && !owner.equals(school.getSchoolIdNumber())) throw denied();
        return school;
    }

    static School owner(SchoolRepository schools, UserRepository users, EmployeeRepository employees, AssignmentTemplate t) {
        if (t == null || t.isCreatedBySystem()) throw denied();
        School school = reference(schools, t.getTenantSchoolId(), t.getSchoolId());
        if (t.getCreatedByUserId() != null) {
            if (!valid(t.getCreatedByUserId())) throw denied();
            var account = users.findByUsername(t.getCreatedByUserId());
            var employee = employees.findByEmailIgnoreCase(t.getCreatedByUserId());
            if (account == null || !account.isEnabled() || account.isPasswordSetupRequired()
                    || employee == null || employee.isArchived()
                    || !t.getCreatedByUserId().equalsIgnoreCase(account.getUsername())
                    || !t.getCreatedByUserId().equalsIgnoreCase(employee.getEmail())
                    || account.getRoles() == null || account.getRoles().stream().noneMatch(r -> r != null
                    && r.getRole() != null && java.util.Set.of("ADMIN", "TEACHER", "GUIDANCE").contains(r.getRole().toUpperCase(java.util.Locale.ROOT)))
                    || account.getRoles().stream().anyMatch(r -> r != null && "STUDENT".equalsIgnoreCase(r.getRole()))
                    || !LegacySchoolIdentity.matches(schools, school, account, employee)) throw denied();
        }
        return school;
    }

    static boolean matches(SchoolRepository schools, UserRepository users, EmployeeRepository employees,
                           AssignmentTemplate template, Object... records) {
        if (global(template)) return true;
        try {
            Object[] all = java.util.Arrays.copyOf(records, records.length + 1);
            all[records.length] = owner(schools, users, employees, template);
            return LegacySchoolIdentity.matches(schools, all);
        } catch (AccessDeniedException | IncorrectResultSizeDataAccessException failure) { return false; }
    }

    private static boolean valid(String value) { return value != null && !value.isBlank() && value.equals(value.trim()); }
    private static boolean empty(String value) { return value == null || value.isBlank(); }
    private static AccessDeniedException denied() { return new AccessDeniedException("Template ownership requires REPS support review"); }
}
