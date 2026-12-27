package com.reps.demogcloud.utils;

import com.reps.demogcloud.models.DisciplinePolicy;

import com.reps.demogcloud.data.InfractionRepository;
import com.reps.demogcloud.data.PunishRepository;
import com.reps.demogcloud.data.SchoolRepository;
import com.reps.demogcloud.data.StudentRepository;
import com.reps.demogcloud.exceptions.ResourceNotFoundException;
import com.reps.demogcloud.models.employee.CurrencyTransferRequest;
import com.reps.demogcloud.models.infraction.Infraction;
import com.reps.demogcloud.models.officeReferral.OfficeReferralCode;
import com.reps.demogcloud.models.officeReferral.OfficeReferralRequest;
import com.reps.demogcloud.models.punishment.Punishment;
import com.reps.demogcloud.models.punishment.PunishmentFormRequest;
import com.reps.demogcloud.models.punishment.PunishmentResponse;
import com.reps.demogcloud.models.punishment.StudentAnswer;
import com.reps.demogcloud.models.punishment.ThreadEvent;
import com.reps.demogcloud.models.school.School;
import com.reps.demogcloud.models.student.Student;
import com.reps.demogcloud.services.EmailService;
import com.reps.demogcloud.services.EmployeeService;
import com.reps.demogcloud.services.GuidanceService;
import com.reps.demogcloud.services.OfficeReferralService;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class PunishmentUtils {

    private final StudentRepository studentRepository;
    private final org.springframework.data.mongodb.core.MongoTemplate mongo;
    private final InfractionRepository infractionRepository;
    private final PunishRepository punishRepository;
    private final SchoolRepository schoolRepository;
    private final EmailService emailService;
    private final EmployeeService employeeService;
    private final GuidanceService guidanceService;
    private final OfficeReferralService officeReferralService;
    private final com.reps.demogcloud.services.email.RequiredNotificationService requiredNotifications;

    private Punishment saveCreatedPunishment(Punishment punishment) {
        if (canonical==null && !requiredNotifications.isEnabled() && punishment.getReflectionWork() == null) return punishRepository.save(punishment);
        return (Punishment) requiredNotifications.saveCreated(punishment);
    }
    private com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess canonical;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setCanonicalWorkflowAccess(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess value){canonical=value;}
    public void validateFormRequest(PunishmentFormRequest formRequest) {
        if (formRequest == null
                || formRequest.getInfractionDescription() == null
                || formRequest.getInfractionDescription().trim().isEmpty()) {
            throw new IllegalArgumentException("Infraction description is required.");
        }
    }

    public Student fetchStudent(String email) {
        return canonical==null?studentRepository.findByStudentEmailIgnoreCase(email):canonical.student(email);
    }

    public Optional<School> fetchSchool(String schoolName) {
        if(canonical!=null){canonical.label(schoolName);return Optional.of(canonical.school());}return schoolRepository.findBySchoolNameIgnoreCase(schoolName);
    }

    public String getClosedLevel(String email, String name, School school) {
        List<Punishment> closed = canonical==null?punishRepository.findByStudentEmailIgnoreCaseAndInfractionNameAndStatus(email, name, "CLOSED"):
                mongo.find(canonical.query().addCriteria(org.springframework.data.mongodb.core.query.Criteria.where("studentEmail").regex(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess.exact(email)).and("infractionName").is(name).and("status").is("CLOSED")),Punishment.class);

        int highest = closed.stream()
                .filter(p -> p.getDisciplineCycle() == null || "legacy".equals(p.getDisciplineCycle()))
                .filter(p -> canonical != null || (school.getSchoolName() != null && school.getSchoolName().equalsIgnoreCase(p.getSchool())))
                .mapToInt(Punishment::getClosedTimes)
                .max()
                .orElse(0);

        return String.valueOf(DisciplinePolicy.nextLevel(highest));
    }

    public Infraction resolveInfraction(PunishmentFormRequest formRequest, School school) {
        String name = formRequest.getInfractionName();
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Select an infraction before submitting.");
        }
        boolean usesDisciplineLevel = DisciplinePolicy.ordinary(name, formRequest.isAdminReferral());
        String level = usesDisciplineLevel ? getClosedLevel(formRequest.getStudentEmail(), name, school) : null;
        return catalog(name, level);
    }

    public Infraction catalog(String name, String level) {
        boolean usesDisciplineLevel = level != null;
        Infraction infraction;
        try {
            infraction = usesDisciplineLevel
                    ? infractionRepository.findByInfractionNameAndInfractionLevel(name, level)
                    : infractionRepository.findByInfractionName(name);
        } catch (IncorrectResultSizeDataAccessException duplicate) {
            throw unavailableInfraction(level);
        }
        if (infraction == null || infraction.getInfractionId() == null || infraction.getInfractionId().isBlank()
                || !name.equals(infraction.getInfractionName())
                || infraction.getInfractionLevel() == null || !infraction.getInfractionLevel().matches("[1-4]")
                || (usesDisciplineLevel && !level.equals(infraction.getInfractionLevel()))) {
            throw unavailableInfraction(level);
        }
        return infraction;
    }

    private ResponseStatusException unavailableInfraction(String level) {
        String requirement = level == null ? "" : " at required level " + level;
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "The selected infraction has no usable catalog definition" + requirement
                        + ". No referrals were saved. Contact your administrator.");
    }

    public Punishment buildPunishment(PunishmentFormRequest formRequest,
                                      Infraction infraction,
                                      Student student,
                                      LocalDate now) {
        Punishment punishment = new Punishment();
        punishment.setStudentEmail(formRequest.getStudentEmail());
        punishment.setTeacherEmail(formRequest.getTeacherEmail());
        punishment.setClassPeriod(formRequest.getInfractionPeriod());
        punishment.setInfractionId(infraction.getInfractionId());
        punishment.setInfractionName(infraction.getInfractionName());
        punishment.setInfractionLevel(infraction.getInfractionLevel());
        punishment.setSchool(student.getSchool());
        punishment.setPunishmentId(UUID.randomUUID().toString());
        punishment.setTimeCreated(now);
        punishment.setClosedTimes(DisciplinePolicy.ordinary(infraction.getInfractionName(), formRequest.isAdminReferral())
                ? Integer.parseInt(infraction.getInfractionLevel()) : 1);

        List<String> descriptions = new ArrayList<>();
        descriptions.add(formRequest.getInfractionDescription());
        punishment.setInfractionDescription(descriptions);

        if(canonical!=null)punishment.setTenantSchoolId(canonical.tenant());
        return punishment;
    }

    public void savePhoneLogIfNeeded(PunishmentFormRequest formRequest, Student student, LocalDate now) {
        if (formRequest.getPhoneLogDescription() != null
                && !formRequest.getPhoneLogDescription().trim().isEmpty()) {

            ThreadEvent log = new ThreadEvent();
            log.setCreatedBy(formRequest.getTeacherEmail());
            log.setDate(now);
            log.setContent(formRequest.getPhoneLogDescription());
            log.setEvent("Phone");

            if (student.getNotesArray() == null) {
                student.setNotesArray(new ArrayList<>());
            }

            student.getNotesArray().add(log);
            var query=org.springframework.data.mongodb.core.query.Query.query(org.springframework.data.mongodb.core.query.Criteria
                    .where("_id").is(student.getStudentIdNumber()).and(canonical==null?"school":"tenantSchoolId").is(canonical==null?student.getSchool():canonical.tenant()).and("archived").ne(true));
            if(mongo.updateFirst(query,new org.springframework.data.mongodb.core.query.Update().push("notesArray",log),Student.class).getMatchedCount()!=1)
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Student changed; phone note was not saved");
        }
    }

    public void linkGuidanceIfNeeded(PunishmentFormRequest request, Student student, Punishment punishment) {
        if (request.getGuidanceDescription() != null
                && !request.getGuidanceDescription().trim().isEmpty()) {
            guidanceService.LinkAssignmentToGuidance(student, request, punishment);
        }
    }

    public PunishmentResponse handlePositiveShoutout(PunishmentFormRequest formRequest,
                                                     Punishment punishment,
                                                     Student student,
                                                     LocalDate now) throws MessagingException {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Positive recognition requires a currency transaction");
        punishment.setStatus("SO");
        punishment.setTimeClosed(now);
        Punishment saved = (Punishment) requiredNotifications.saveCurrencyCreated(punishment);
        linkGuidanceIfNeeded(formRequest, student, saved);
        return requiredNotifications.response(saved);
    }

    public PunishmentResponse handleBasicClose(String status,
                                               PunishmentFormRequest formRequest,
                                               Punishment punishment,
                                               Student student,
                                               LocalDate now) throws MessagingException {
        punishment.setStatus(status);
        punishment.setTimeClosed(now);
        Punishment saved = saveCreatedPunishment(punishment);

        linkGuidanceIfNeeded(formRequest, student, saved);
        if (canonical!=null || requiredNotifications.isEnabled()) return requiredNotifications.response(saved);

        return emailService.sendEmailBasedOnType(formRequest, saved, emailService);
    }

    public PunishmentResponse handleLevelFourReferral(PunishmentFormRequest formRequest,
                                                      Punishment punishment,
                                                      Student student) throws MessagingException {
        OfficeReferralCode code = new OfficeReferralCode();
        code.setCodeKey(42);
        code.setCodeName("Failure to Comply with Disciplinary Actions");

        OfficeReferralRequest referral = new OfficeReferralRequest();
        referral.setReferralCode(code);
        referral.setReferralDescription(new ArrayList<>(List.of(formRequest.getInfractionDescription())));
        referral.setStudentEmail(formRequest.getStudentEmail());
        referral.setTeacherEmail(formRequest.getTeacherEmail());
        referral.setCurrency(0);
        referral.setClassPeriod(formRequest.getInfractionPeriod());

        if (punishment.getIncidentKind() != null) {
            var linked = officeReferralService.recordIncident(referral, punishment);
            punishment.setReflectionOfficeId(linked.getOfficeReferralId());
            punishment.setStatus("CLOSED");
            punishment.setTimeClosed(punishment.getTimeCreated());
            punishment.setClosedTimes(4);
            return recordIncident(formRequest, student, punishment);
        }
        var office = punishment.getReflectionWork() == null
                ? officeReferralService.createNewOfficeReferral(referral)
                : officeReferralService.createEscalation(referral, punishment.getPunishmentId());
        if (punishment.getReflectionWork() != null) punishment.setReflectionOfficeId(office.getOfficeReferralId());

        punishment.setStatus("CLOSED");
        punishment.setTimeClosed(LocalDate.now());
        punishment.setClosedTimes(punishment.getClosedTimes() + 1);
        Punishment saved = saveCreatedPunishment(punishment);

        linkGuidanceIfNeeded(formRequest, student, saved);
        if (canonical!=null || requiredNotifications.isEnabled()) return requiredNotifications.response(saved);

        return emailService.sendEmailBasedOnType(formRequest, saved, emailService);
    }

    public PunishmentResponse recordIncident(PunishmentFormRequest request, Student student, Punishment punishment) {
        var saved = (Punishment) requiredNotifications.saveIncident(punishment);
        linkGuidanceIfNeeded(request, student, saved);
        return requiredNotifications.response(saved);
    }

    public PunishmentResponse handleAdminReferral(PunishmentFormRequest formRequest,
                                                  Punishment punishment,
                                                  Student student,
                                                  LocalDate now) throws MessagingException {
        punishment.setStatus("OPEN");
        punishment.setTimeClosed(now);
        Punishment saved = saveCreatedPunishment(punishment);

        linkGuidanceIfNeeded(formRequest, student, saved);
        if (canonical!=null || requiredNotifications.isEnabled()) return requiredNotifications.response(saved);

        return emailService.sendEmailBasedOnType(formRequest, saved, emailService);
    }

    public PunishmentResponse handleDefaultOpen(PunishmentFormRequest formRequest,
                                                Punishment punishment,
                                                Student student) throws MessagingException {
        List<Punishment> openOrPending = new ArrayList<>();
        openOrPending.addAll(canonical==null?punishRepository.findByStudentEmailIgnoreCaseAndInfractionNameAndStatus(punishment.getStudentEmail(),punishment.getInfractionName(),"OPEN"):mongo.find(canonical.query().addCriteria(org.springframework.data.mongodb.core.query.Criteria.where("studentEmail").is(punishment.getStudentEmail()).and("infractionName").is(punishment.getInfractionName()).and("status").is("OPEN")),Punishment.class));
        openOrPending.addAll(canonical==null?punishRepository.findByStudentEmailIgnoreCaseAndInfractionNameAndStatus(punishment.getStudentEmail(),punishment.getInfractionName(),"PENDING"):mongo.find(canonical.query().addCriteria(org.springframework.data.mongodb.core.query.Criteria.where("studentEmail").is(punishment.getStudentEmail()).and("infractionName").is(punishment.getInfractionName()).and("status").is("PENDING")),Punishment.class));

        List<Punishment> existing = openOrPending.stream()
                .filter(p -> !p.isArchived())
                .toList();

        if (existing.isEmpty()) {
            punishment.setStatus("OPEN");
        } else {
            punishment.setStatus("CFR");
            punishment.setTimeClosed(LocalDate.now());
            punishment.setAssignmentTemplateId(null);
            punishment.setAssignmentWork(null);
        }

        Punishment saved = saveCreatedPunishment(punishment);

        linkGuidanceIfNeeded(formRequest, student, saved);
        if (canonical!=null || requiredNotifications.isEnabled()) return requiredNotifications.response(saved);

        if ("CFR".equals(punishment.getStatus())) {
            return emailService.sendCFREmailBasedOnType(saved);
        }

        return emailService.sendEmailBasedOnType(formRequest, saved, emailService);
    }

    public Punishment fetchOpenPunishment(String studentEmail, String infractionName) {
        return punishRepository.findByStudentEmailIgnoreCaseAndInfractionNameAndStatus(
                        studentEmail, infractionName, "OPEN")
                .stream()
                .filter(p -> !p.isArchived())
                .findFirst()
                .orElseThrow(() ->
                        new ResourceNotFoundException("No open punishments found for " + studentEmail));
    }

    public void appendStudentAnswers(Punishment punishment, List<StudentAnswer> answers) {
        List<String> existing = punishment.getInfractionDescription();
        if (existing == null) {
            existing = new ArrayList<>();
        }

        if (answers != null) {
            for (StudentAnswer answer : answers) {
                if (answer != null) {
                    existing.add(answer.toString());
                }
            }
        }

        punishment.setInfractionDescription(existing);
    }
}
