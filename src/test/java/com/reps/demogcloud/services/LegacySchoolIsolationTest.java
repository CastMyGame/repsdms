package com.reps.demogcloud.services;

import com.reps.demogcloud.data.*;
import com.reps.demogcloud.models.employee.Employee;
import com.reps.demogcloud.models.student.Student;
import com.reps.demogcloud.models.school.School;
import com.reps.demogcloud.models.punishment.Punishment;
import com.reps.demogcloud.models.officeReferral.OfficeReferral;
import com.reps.demogcloud.models.guidance.GuidanceReferral;
import com.reps.demogcloud.security.models.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual legacy authorization services, synthetic persisted records, no database or provider. */
class LegacySchoolIsolationTest {
    final UserRepository users=mock(UserRepository.class);
    final StudentRepository students=mock(StudentRepository.class);
    final EmployeeRepository employees=mock(EmployeeRepository.class);
    final SchoolRepository schools=mock(SchoolRepository.class);
    final PunishRepository cases=mock(PunishRepository.class);
    final UserContextService context=new UserContextService(users,students,employees,schools);
    final WorkflowAccessService access=new WorkflowAccessService(users,employees,students,schools,cases,mock(AssignmentTemplateRepository.class),context);
    UserModel actor; Employee profile; Student child; School a,b;

    @BeforeEach void seed(){
        a=school("school-A");b=school("school-B");
        when(schools.findById("school-A")).thenReturn(Optional.of(a));
        when(schools.findById("school-B")).thenReturn(Optional.of(b));
        when(schools.findBySchoolNameIgnoreCase("Same School")).thenThrow(new IncorrectResultSizeDataAccessException(1,2));
        actor=new UserModel();actor.setId("account-A");actor.setUsername("admin@example.test");
        actor.setPassword("synthetic");actor.setEnabled(true);actor.setPasswordSetupRequired(false);
        actor.setSchool("Same School");actor.setTenantSchoolId("school-A");role("ADMIN");
        profile=new Employee();profile.setEmployeeId("profile-A");profile.setEmail(actor.getUsername());
        profile.setSchool("Same School");profile.setTenantSchoolId("school-A");profile.setRoles(actor.getRoles());
        child=new Student();child.setStudentIdNumber("child-B");child.setStudentEmail("child@example.test");
        child.setSchool("Same School");child.setTenantSchoolId("school-B");
        when(users.findByUsername(actor.getUsername())).thenReturn(actor);
        when(employees.findByEmailIgnoreCase(actor.getUsername())).thenReturn(profile);
        when(students.findByStudentEmailIgnoreCase(child.getStudentEmail())).thenReturn(child);
        login();
    }
    static School school(String id){var s=new School();s.setSchoolIdNumber(id);s.setSchoolName("Same School");return s;}
    void role(String role){actor.setRoles(Set.of(new RoleModel(null,role)));}
    void login(){var p=new AccountPrincipal(actor,List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p,null,p.getAuthorities()));}
    void sameOwner(){child.setTenantSchoolId("school-A");}
    void uniqueLegacy(){actor.setTenantSchoolId(null);profile.setTenantSchoolId(null);child.setTenantSchoolId(null);doReturn(Optional.of(a)).when(schools).findBySchoolNameIgnoreCase("Same School");}
    Punishment punishment(String owner){var p=new Punishment();p.setPunishmentId("case");p.setStudentEmail(child.getStudentEmail());p.setSchool("Same School");p.setTenantSchoolId(owner);p.setTeacherEmail(actor.getUsername());return p;}
    GuidanceReferral guidance(String owner){var r=new GuidanceReferral();r.setStudentEmail(child.getStudentEmail());r.setSchool("Same School");r.setTenantSchoolId(owner);r.setTeacherEmail(actor.getUsername());return r;}
    @AfterEach void clear(){SecurityContextHolder.clearContext();}

    @Test void distinctSameNameSchoolIdsDenyAdministratorAndCommunication(){
        assertFalse(access.canReadStudent(child.getStudentEmail()));
        assertFalse(context.hasIndependentStudentAccess(actor.getUsername(),child));
        assertThrows(AccessDeniedException.class,()->context.requireStaffInStudentSchool(actor.getUsername(),child));
        assertThrows(AccessDeniedException.class,()->context.requireRecordedCaseCommunicationAccess(actor.getUsername(),actor.getUsername(),actor.getUsername(),child));
    }
    @Test void matchingCanonicalOwnersRemainUsableEvenWithDuplicateDisplayNames(){sameOwner();assertTrue(access.canReadStudent(child.getStudentEmail()));assertTrue(context.hasIndependentStudentAccess(actor.getUsername(),child));}
    @Test void conflictingAccountAndProfileCannotBorrowSameLabel(){sameOwner();profile.setTenantSchoolId("school-B");assertFalse(access.canReadStudent(child.getStudentEmail()));assertThrows(AccessDeniedException.class,context::getCurrentStaffEmail);}
    @Test void unboundRecordsWithAmbiguousNameFailClosed(){actor.setTenantSchoolId(null);profile.setTenantSchoolId(null);child.setTenantSchoolId(null);assertFalse(access.canReadStudent(child.getStudentEmail()));assertFalse(access.canReadCase(punishment(null)));}
    @Test void oneUnboundRecordCannotBorrowBoundOwnersDuplicateName(){sameOwner();child.setTenantSchoolId(null);assertFalse(access.canReadStudent(child.getStudentEmail()));}
    @Test void nonexistentCanonicalOwnerNeverFallsBackToUniqueName(){uniqueLegacy();child.setTenantSchoolId("unknown");assertFalse(access.canReadStudent(child.getStudentEmail()));}
    @Test void malformedCanonicalOwnerNeverFallsBack(){sameOwner();child.setTenantSchoolId(" school-A ");assertFalse(access.canReadStudent(child.getStudentEmail()));child.setTenantSchoolId("");assertFalse(access.canReadStudent(child.getStudentEmail()));}
    @Test void missingPersistedSchoolDeniesUnboundLegacyRecords(){uniqueLegacy();when(schools.findBySchoolNameIgnoreCase("Same School")).thenReturn(Optional.empty());assertFalse(access.canReadStudent(child.getStudentEmail()));}
    @Test void canonicalLookupMustReturnTheRequestedIdentity(){sameOwner();when(schools.findById("school-A")).thenReturn(Optional.of(b));assertFalse(access.canReadStudent(child.getStudentEmail()));}
    @Test void independentlySupportedUniqueLegacySchoolStillWorksWithoutAssigningOwners(){uniqueLegacy();assertTrue(access.canReadStudent(child.getStudentEmail()));assertTrue(context.hasIndependentStudentAccess(actor.getUsername(),child));assertNull(actor.getTenantSchoolId());assertNull(profile.getTenantSchoolId());assertNull(child.getTenantSchoolId());verify(schools,never()).save(any());verify(users,never()).save(any());verify(students,never()).save(any());}
    @Test void uniqueLegacyAndMatchingBoundRecordCanShareVerifiedSchool(){uniqueLegacy();child.setTenantSchoolId("school-A");assertTrue(access.canReadStudent(child.getStudentEmail()));}
    @Test void missingActorProfileCannotAuthorizeEvenStudentSelfAccess(){sameOwner();when(employees.findByEmailIgnoreCase(actor.getUsername())).thenReturn(null);assertFalse(access.canReadStudent(child.getStudentEmail()));}
    @Test void teacherRosterAndGuidanceRelationshipRestrictionsArePreserved(){
        sameOwner();role("TEACHER");profile.setRoles(actor.getRoles());assertFalse(access.canReadStudent(child.getStudentEmail()));
        var roster=new Employee.ClassRoster();roster.setClassRoster(List.of(child.getStudentEmail()));profile.setClasses(List.of(roster));assertTrue(access.canReadStudent(child.getStudentEmail()));
        child.setTenantSchoolId("school-B");assertFalse(access.canReadStudent(child.getStudentEmail()));
        sameOwner();role("GUIDANCE");profile.setRoles(actor.getRoles());assertFalse(access.canReadStudent(child.getStudentEmail()));child.setGuidanceEmail(actor.getUsername());assertTrue(access.canReadStudent(child.getStudentEmail()));
    }
    @Test void studentCanReadOnlySelfWithConsistentPersistedMembership(){
        role("STUDENT");actor.setUsername(child.getStudentEmail());when(users.findByUsername(child.getStudentEmail())).thenReturn(actor);login();
        assertFalse(access.canReadStudent(child.getStudentEmail()));sameOwner();assertTrue(access.canReadStudent(child.getStudentEmail()));
        child.setArchived(true);assertFalse(access.canReadStudent(child.getStudentEmail()));
    }
    @Test void authorFallbackCannotBypassStudentOrCaseOwnerMismatch(){
        role("TEACHER");profile.setRoles(actor.getRoles());
        assertFalse(access.canReadCase(punishment("school-B")));sameOwner();assertFalse(access.canReadCase(punishment("school-B")));
        var owned=punishment("school-A");assertTrue(access.canReadCase(owned));when(cases.findById("case")).thenReturn(Optional.of(punishment("school-B")));assertThrows(AccessDeniedException.class,()->access.requireCase("case"));
    }
    @Test void archivedStudentHistoricalAuthorAccessRetainsIdentityBoundary(){
        sameOwner();role("TEACHER");profile.setRoles(actor.getRoles());child.setArchived(true);
        assertFalse(access.canReadStudent(child.getStudentEmail()));assertTrue(access.canReadCase(punishment("school-A")));
        assertFalse(access.canReadCase(punishment("school-B")));child.setTenantSchoolId("school-B");assertFalse(access.canReadCase(punishment("school-A")));
    }
    @Test void officeProjectionPreservesItsStoredOwnerForInheritedCaseCheck(){
        sameOwner();var office=new OfficeReferral();office.setStudentEmail(child.getStudentEmail());office.setSchool("Same School");office.setTeacherEmail(actor.getUsername());office.setTenantSchoolId("school-B");
        assertFalse(access.canReadOffice(office));office.setTenantSchoolId("school-A");assertTrue(access.canReadOffice(office));
    }
    @Test void guidanceAdministratorCannotBypassRecordOrStudentOwnership(){
        assertFalse(context.canReadGuidance(guidance("school-B")));sameOwner();assertFalse(context.canReadGuidance(guidance("school-B")));assertTrue(context.canReadGuidance(guidance("school-A")));
        assertThrows(AccessDeniedException.class,()->context.requireRecordedGuidanceAccess(actor.getUsername(),guidance("school-B")));
    }
    @Test void sameTenantChecksRecordOwnerAndSameSchoolLabelCannotSelectAmongDuplicates(){
        assertFalse(access.sameTenant(child));sameOwner();assertTrue(access.sameTenant(child));assertFalse(access.sameSchool("Same School"));
        uniqueLegacy();assertTrue(access.sameSchool("Same School"));assertFalse(access.sameSchool("Other School"));
    }
    @Test void disabledArchivedAndUnrelatedActorsDoNotGainAuthority(){
        sameOwner();actor.setEnabled(false);assertThrows(AccessDeniedException.class,()->access.canReadStudent(child.getStudentEmail()));actor.setEnabled(true);
        profile.setArchived(true);assertThrows(AccessDeniedException.class,context::getCurrentStaffEmail);profile.setArchived(false);
        role("TEACHER");profile.setRoles(actor.getRoles());child.setSpotters(List.of(actor.getUsername()));assertFalse(access.canReadStudent(child.getStudentEmail()));
    }
}
