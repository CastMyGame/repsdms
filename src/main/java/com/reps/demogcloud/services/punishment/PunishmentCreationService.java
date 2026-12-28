package com.reps.demogcloud.services.punishment;

import com.reps.demogcloud.models.DisciplinePolicy;

import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import com.reps.demogcloud.models.enums.InfractionType;
import com.reps.demogcloud.models.infraction.Infraction;
import com.reps.demogcloud.models.punishment.Punishment;
import com.reps.demogcloud.models.punishment.PunishmentFormRequest;
import com.reps.demogcloud.models.punishment.PunishmentResponse;
import com.reps.demogcloud.models.school.School;
import com.reps.demogcloud.models.student.Student;
import com.reps.demogcloud.services.AssignmentService;
import com.reps.demogcloud.services.UserContextService;
import com.reps.demogcloud.services.email.EmailSenderService;
import com.reps.demogcloud.utils.PunishmentUtils;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class PunishmentCreationService {

    @org.springframework.beans.factory.annotation.Value("${reps.assignments.reflections-enabled:false}")
    private boolean reflectionsEnabled;

    private final PunishmentUtils punishmentUtils;
    private final AssignmentService assignmentService;
    private final UserContextService userContextService;
    private final EmailSenderService emailSenderService;
    private final com.reps.demogcloud.services.email.RequiredNotificationService requiredNotifications;

    private final com.reps.demogcloud.services.currency.CurrencyService currency;

    private com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess canonical;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setCanonicalWorkflowAccess(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess value){canonical=value;}
    public record Prepared(PunishmentFormRequest request,Student student,Punishment punishment,Infraction infraction,LocalDate now) {}

    public PunishmentResponse createNewPunishForm(PunishmentFormRequest formRequest) throws MessagingException {
        if (incidents != null && ordinary(formRequest)) return record(List.of(formRequest)).get(0);
        if (formRequest!=null && InfractionType.POSITIVE.getLabel().equals(formRequest.getInfractionName()))
            return award(java.util.List.of(formRequest)).get(0);
        if(canonical!=null)return canonical.atomic(()->{try{return persist(prepare(formRequest));}catch(MessagingException failure){throw new IllegalStateException("Canonical case persistence failed",failure);}});
        return persist(prepare(formRequest));
    }
    @org.springframework.beans.factory.annotation.Autowired
    private DisciplineIncidents incidents;

    private boolean ordinary(PunishmentFormRequest r) {
        return r != null && DisciplinePolicy.ordinary(r.getInfractionName(), r.isAdminReferral());
    }

    private List<PunishmentResponse> record(List<PunishmentFormRequest> requests) {
        if (!requests.stream().allMatch(this::ordinary))
            throw new IllegalArgumentException("Submit ordinary incidents separately from other records.");
        return incidents.execute(userContextService.getCurrentStaffEmail(), requiredNotifications.actionId(), requests, () -> {
            var results = new ArrayList<PunishmentResponse>();
            var seen = new java.util.HashSet<String>();
            for (var request : requests) {
                var item = prepare(request);
                if (!seen.add(item.punishment().getPunishmentId()))
                    throw new IllegalArgumentException("Submit identical incidents with separate action IDs.");
                try { results.add(persist(item)); }
                catch (MessagingException failure) { throw new IllegalStateException("Incident failed", failure); }
            }
            return results;
        });
    }

    private Prepared prepare(PunishmentFormRequest formRequest) {
        punishmentUtils.validateFormRequest(formRequest);
        LocalDate now = LocalDate.now();

        Student student = punishmentUtils.fetchStudent(formRequest.getStudentEmail());
        String actor = userContextService.getCurrentStaffEmail();
        userContextService.requireStaffInStudentSchool(actor, student);
        if (!userContextService.hasIndependentStudentAccess(actor, student))
            throw new org.springframework.security.access.AccessDeniedException("Access denied");
        if(canonical!=null){canonical.staff();if(formRequest.getTeacherEmail()!=null && !formRequest.getTeacherEmail().isBlank() && !actor.equalsIgnoreCase(formRequest.getTeacherEmail()))throw new org.springframework.security.access.AccessDeniedException("Access denied");canonical.prepare(com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.PUNISHMENT,student);}
        formRequest.setTeacherEmail(actor);
        String managedId = null;
        boolean serialized = incidents != null && ordinary(formRequest);
        if (serialized || canonical!=null || requiredNotifications.isEnabled() || InfractionType.POSITIVE.getLabel().equals(formRequest.getInfractionName())) {
            managedId = requiredNotifications.creationId("punishment", student.getStudentEmail(),java.util.Arrays.asList(
                    formRequest.getInfractionName(),formRequest.getInfractionPeriod(),formRequest.getInfractionDescription(),formRequest.getCurrency(),
                    formRequest.getGuidanceDescription(),formRequest.getPhoneLogDescription(),formRequest.isAdminReferral(),formRequest.isGuidanceReferral()));
            Punishment existing = requiredNotifications.existingCreation(managedId, Punishment.class);
            if (existing != null && !InfractionType.POSITIVE.getLabel().equals(formRequest.getInfractionName()))
                return new Prepared(formRequest,student,existing,null,now);
        }
        Optional<School> schoolOpt = canonical==null?punishmentUtils.fetchSchool(student.getSchool()):Optional.of(canonical.school());

        School school = schoolOpt.orElseThrow(() ->
                new IllegalStateException("School not found: " + student.getSchool())
        );

        var decision = serialized ? incidents.decide(school, student.getStudentEmail(), formRequest.getInfractionName()) : null;
        var original = serialized ? decision.original() : null;
        if (serialized) now = decision.date();
        Infraction infraction = original != null
                ? new Infraction(original.getInfractionId(), original.getInfractionName(), original.getInfractionLevel())
                : serialized && decision.subsequent() ? punishmentUtils.catalog(formRequest.getInfractionName(), "4")
                : punishmentUtils.resolveInfraction(formRequest, school);
        Punishment punishment = punishmentUtils.buildPunishment(formRequest, infraction, student, now);
        boolean ordinary = DisciplinePolicy.ordinary(infraction.getInfractionName(), formRequest.isAdminReferral());
        boolean escalation = DisciplinePolicy.escalation(infraction.getInfractionName(), punishment.getInfractionLevel(), formRequest.isAdminReferral());
        if (managedId != null) punishment.setPunishmentId(managedId);
        if(canonical!=null){
            if(formRequest.isAdminReferral() || escalation)canonical.prepare(com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE,student);
            if(formRequest.getGuidanceDescription()!=null && !formRequest.getGuidanceDescription().isBlank())canonical.prepare(com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.GUIDANCE,student);
        }

        if (serialized) {
            punishment.setDisciplineCycle(DisciplineIncidents.CYCLE);
            punishment.setIncidentAt(decision.instant());
            punishment.setStudentEmail(student.getStudentEmail());
            punishment.setIncidentKind(original != null ? "CFR" : !escalation ? "INTERVENTION"
                    : decision.subsequent() ? "SUBSEQUENT" : "INITIAL");
            if (original != null) {
                punishment.setStatus("CFR");
                punishment.setOriginalInterventionId(original.getPunishmentId());
                punishment.setOutstandingState(DisciplineIncidents.progress(original));
                punishment.setClosedTimes(0);
            } else if (!escalation) punishment.setStatus("OPEN");
        }
        if (ordinary && !escalation && original == null) try {
            int level = Integer.parseInt(punishment.getInfractionLevel());
            if(level<1) throw new IllegalArgumentException("Invalid assignment level");

            String teacherEmail = punishment.getTeacherEmail();
            String schoolIdOrName = canonical==null?student.getSchool():canonical.tenant();
            String infractionName = infraction.getInfractionName();

            AssignmentTemplate template = assignmentService.resolveForCase(
                    teacherEmail,
                    schoolIdOrName,
                    infractionName,
                    level
            );

            if (template == null) throw new IllegalArgumentException("Assignment unavailable");
            punishment.setAssignmentTemplateId(template.getId());
            punishment.setAssignmentWork(com.reps.demogcloud.models.assignments.AssignmentWork.assigned(template));
        } catch (IllegalArgumentException e) {
            punishment.setAssignmentWork(com.reps.demogcloud.models.assignments.AssignmentWork.unavailable(
                    "No usable assignment could be attached. Staff must review templates and explicitly attach an assignment."));
            log.info("Assignment could not be attached; case creation continues with assignment unavailable");
        }

        // Never downgrade the mandatory link when review is temporarily disabled.
        if (escalation && (serialized ? !decision.subsequent() || (reflectionsEnabled && decision.eligible()) : reflectionsEnabled)) {
            if (managedId == null) {
                String id = requiredNotifications.creationId("reflection", student.getStudentEmail(),
                        java.util.Arrays.asList(formRequest.getInfractionName(), formRequest.getInfractionPeriod(),
                                formRequest.getInfractionDescription(), formRequest.getCurrency(),
                                formRequest.getGuidanceDescription(), formRequest.getPhoneLogDescription(), formRequest.isGuidanceReferral()));
                var existing = requiredNotifications.existingCreation(id, Punishment.class);
                if (existing != null) return new Prepared(formRequest, student, existing, null, now);
                punishment.setPunishmentId(id);
            }
            try {
                var template = assignmentService.resolveForCase(actor, canonical == null ? student.getSchool() : canonical.tenant(),
                        infraction.getInfractionName(), 4);
                var work = com.reps.demogcloud.models.assignments.AssignmentWork.reflection(template);
                if (serialized && decision.subsequent()) {
                    punishment.setOptionalReflection(true);
                    work.setState("OFFERED");
                }
                punishment.setReflectionWork(work);
                punishment.setAssignmentTemplateId(template.getId());
            } catch (IllegalArgumentException unavailable) {
                if (!serialized || !decision.subsequent()) punishment.setReflectionWork(com.reps.demogcloud.models.assignments.AssignmentWork.unavailable(
                        "No approved Level 4 reflection was available. No assignment was issued. Contact school staff."));
            }
        }
        if(canonical!=null)canonical.bindNew(punishment);
        return new Prepared(formRequest,student,punishment,infraction,now);
    }
    private PunishmentResponse persist(Prepared prepared) throws MessagingException {
        var formRequest=prepared.request();var student=prepared.student();var punishment=prepared.punishment();
        var infraction=prepared.infraction();var now=prepared.now();
        if(infraction==null) return requiredNotifications.response(punishment);
        punishmentUtils.savePhoneLogIfNeeded(formRequest, student, now);

        String infractionName = infraction.getInfractionName();
        boolean isAdminReferral = formRequest.isAdminReferral();

        if (InfractionType.POSITIVE.getLabel().equals(infractionName)) {
            return punishmentUtils.handlePositiveShoutout(formRequest, punishment, student, now);
        }

        if (InfractionType.BEHAVIORAL.getLabel().equals(infractionName)) {
            return punishmentUtils.handleBasicClose("BC", formRequest, punishment, student, now);
        }

        if (InfractionType.ACADEMIC.getLabel().equals(infractionName)) {
            return punishmentUtils.handleBasicClose("AC", formRequest, punishment, student, now);
        }

        if (InfractionType.INCOMPLETE_WORK.getLabel().equals(infractionName)) {
            return punishmentUtils.handleBasicClose("PENDING", formRequest, punishment, student, now);
        }

        if (DisciplinePolicy.escalation(infractionName, punishment.getInfractionLevel(), isAdminReferral)) {
            return punishmentUtils.handleLevelFourReferral(formRequest, punishment, student);
        }

        if (isAdminReferral) {
            return punishmentUtils.handleAdminReferral(formRequest, punishment, student, now);
        }

        if (punishment.getIncidentKind() != null)
            return punishmentUtils.recordIncident(formRequest, student, punishment);
        return punishmentUtils.handleDefaultOpen(formRequest, punishment, student);
    }

    public List<PunishmentResponse> createNewPunishFormBulk(List<PunishmentFormRequest> listRequest) throws MessagingException {
        if (incidents != null && listRequest != null && listRequest.stream().anyMatch(this::ordinary)) return record(listRequest);
        if(listRequest!=null && listRequest.stream().anyMatch(r->r!=null && InfractionType.POSITIVE.getLabel().equals(r.getInfractionName())))
            return award(listRequest);
        if(canonical!=null)return canonical.atomic(()->{
            var prepared=listRequest.stream().map(this::prepare).toList();var results=new ArrayList<PunishmentResponse>();
            for(var item:prepared)try{results.add(persist(item));}catch(MessagingException failure){throw new IllegalStateException("Canonical case persistence failed",failure);}return results;
        });
        List<PunishmentResponse> punishmentResponses = new ArrayList<>();
        // Validate every student before any case, phone log, guidance or notification write.
        List<Prepared> prepared = listRequest.stream().map(this::prepare).toList();
        for (Prepared item : prepared) {
            punishmentResponses.add(persist(item));
        }
        return punishmentResponses;
    }
    private List<PunishmentResponse> award(List<PunishmentFormRequest> requests) {
        if(requests.stream().anyMatch(r->r==null || !InfractionType.POSITIVE.getLabel().equals(r.getInfractionName())
                || r.isAdminReferral() || r.isGuidanceReferral()))
            throw new IllegalArgumentException("Positive recognition cannot be mixed with referrals or other case types");
        String actor=userContextService.getCurrentStaffEmail();
        // Check even receipt replays before entering the transactional currency path.
        for (var request : requests) {
            var student = punishmentUtils.fetchStudent(request.getStudentEmail());
            userContextService.requireStaffInStudentSchool(actor, student);
            if (!userContextService.hasIndependentStudentAccess(actor, student))
                throw new org.springframework.security.access.AccessDeniedException("Access denied");
            request.setTeacherEmail(actor);
        }
        // Hash trusted actor identity; frontend sender overrides cannot affect the receipt.
        return currency.award(requests,()->requests.stream().map(this::prepare).toList(),item->{
            try {persist(item);} catch(MessagingException impossible) {throw new IllegalStateException("Recognition persistence failed",impossible);}
        });
    }

}
