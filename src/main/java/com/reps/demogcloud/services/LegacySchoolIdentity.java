package com.reps.demogcloud.services;

import com.reps.demogcloud.data.SchoolRepository;
import com.reps.demogcloud.models.school.School;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.access.AccessDeniedException;

/** Read-only identity check for trusted persisted records on legacy authorization paths.
 * This does not adopt ownership or enable canonical adapters. An unbound record needs
 * an independently existing, unique School; display-label equality alone is insufficient. */
final class LegacySchoolIdentity {
    private LegacySchoolIdentity() {}

    static void requireSame(SchoolRepository schools, Object... records) {
        if (schools == null || records.length < 2) throw denied();
        String owner = null;
        try {
            for (Object record : records) {
                String resolved = resolve(schools, record);
                if (owner != null && !owner.equals(resolved)) throw denied();
                owner = resolved;
            }
        } catch (IncorrectResultSizeDataAccessException ambiguous) { throw denied(); }
    }

    static boolean matches(SchoolRepository schools, Object... records) {
        try { requireSame(schools, records); return true; }
        catch (AccessDeniedException denied) { return false; }
    }

    /** A caller-supplied label can restrict access, never choose a canonical owner. */
    static boolean matchesLabel(SchoolRepository schools, String label, Object... records) {
        if (schools == null || label == null || label.isBlank()) return false;
        try {
            School school = schools.findBySchoolNameIgnoreCase(label).orElseThrow(LegacySchoolIdentity::denied);
            if (!label.equalsIgnoreCase(school.getSchoolName())) return false;
            Object[] all = java.util.Arrays.copyOf(records, records.length + 1);
            all[records.length] = school;
            requireSame(schools, all);
            return true;
        } catch (AccessDeniedException | IncorrectResultSizeDataAccessException denied) { return false; }
    }

    private static String resolve(SchoolRepository schools, Object record) {
        if (record == null) throw denied();
        String label, owner;
        if (record instanceof School school) {
            label = school.getSchoolName(); owner = school.getSchoolIdNumber();
            if (!valid(owner)) throw denied();
        } else {
            var bean = new BeanWrapperImpl(record);
            if (!bean.isReadableProperty("school")) throw denied();
            label = (String) bean.getPropertyValue("school");
            owner = bean.isReadableProperty("tenantSchoolId") ? (String) bean.getPropertyValue("tenantSchoolId") : null;
        }
        if (label == null || label.isBlank() || owner != null && !valid(owner)) throw denied();
        School school = owner == null
                ? schools.findBySchoolNameIgnoreCase(label).orElseThrow(LegacySchoolIdentity::denied)
                : schools.findById(owner).orElseThrow(LegacySchoolIdentity::denied);
        if (!valid(school.getSchoolIdNumber()) || school.getSchoolName() == null
                || !label.equalsIgnoreCase(school.getSchoolName())
                || owner != null && !owner.equals(school.getSchoolIdNumber())) throw denied();
        return school.getSchoolIdNumber();
    }

    private static boolean valid(String id) { return id != null && !id.isBlank() && id.equals(id.trim()); }
    private static AccessDeniedException denied() { return new AccessDeniedException("School identity requires REPS support review"); }
}
