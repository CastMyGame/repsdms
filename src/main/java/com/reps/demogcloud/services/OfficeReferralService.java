package com.reps.demogcloud.services;

import com.reps.demogcloud.data.OfficeReferralRepository;
import com.reps.demogcloud.models.punishment.Punishment;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.access.AccessDeniedException;
import com.reps.demogcloud.data.SchoolRepository;
import com.reps.demogcloud.data.StudentRepository;
import com.reps.demogcloud.exceptions.ResourceNotFoundException;
import com.reps.demogcloud.models.dto.TeacherDTO;
import com.reps.demogcloud.models.officeReferral.OfficeReferral;
import com.reps.demogcloud.models.officeReferral.OfficeReferralCloseRequest;
import com.reps.demogcloud.models.officeReferral.OfficeReferralRequest;
import com.reps.demogcloud.models.officeReferral.OfficeReferralResponse;
import com.reps.demogcloud.models.school.School;
import com.reps.demogcloud.models.student.Student;
import com.reps.demogcloud.utils.OfficeReferralUtils;
import com.reps.demogcloud.services.email.EmailSenderService;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class OfficeReferralService {

    @org.springframework.beans.factory.annotation.Value("${reps.assignments.reflections-enabled:false}")
    private boolean reflectionsEnabled;

    private final WorkflowAccessService access;
    private final StudentRepository studentRepository;
    private final SchoolRepository schoolRepository;
    private final OfficeReferralRepository officeReferralRepository;
    private final EmailService emailService;
    private final OfficeReferralUtils officeReferralUtils;
    private final MongoTemplate mongoTemplate;
    private final UserContextService userContextService;
    private final EmailSenderService emailSenderService;
    private final com.reps.demogcloud.services.email.RequiredNotificationService requiredNotifications;

    private com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess canonical;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setCanonicalWorkflowAccess(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess value){canonical=value;}
    private List<OfficeReferral> scoped(Criteria criteria){return mongoTemplate.find(canonical.query().addCriteria(criteria),OfficeReferral.class).stream().filter(r->canonical.canReadRecord(r,com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE)).toList();}
    private OfficeReferral managedChange(String id, String event, String comment) {
        OfficeReferral referral=canonical==null?officeReferralRepository.findByOfficeReferralId(id):canonical.record(id,OfficeReferral.class,com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE);
        if(referral==null) throw new ResourceNotFoundException("Case not found");
        if(("CLOSED".equals(event) && "CLOSED".equals(referral.getStatus()))
                || ("REJECTED".equals(event) && "OPEN".equals(referral.getStatus()))
                || ("SUBMITTED".equals(event) && "PENDING".equals(referral.getStatus()))) {
            requiredNotifications.requireActionAccess(referral,event); return referral;
        }
        if("SUBMITTED".equals(event) && "CLOSED".equals(referral.getStatus())) throw new IllegalStateException("Closed cases cannot be submitted again");
        if ("CLOSED".equals(event)) requireClosureEligible(referral, comment);
        if(canonical!=null)canonical.action(referral,event);
        if(!requiredNotifications.prepare(referral,event)) return referral;
        if("CLOSED".equals(event)) {
            referral.setStatus("CLOSED"); referral.setTimeClosed(LocalDate.now());
            referral.setClosedBy(userContextService.getCurrentStaffEmail());
            if (comment != null && !comment.isBlank()) referral.setRemediation(comment);
        } else if("SUBMITTED".equals(event)) { referral.setStatus("PENDING"); referral.setTimeClosed(LocalDate.now()); }
        else if("REJECTED".equals(event)) {
            var description=referral.getReferralDescription();
            if(description==null || description.isEmpty()) throw new IllegalArgumentException("Submitted answers are missing");
            referral.setAnswerHistory(new Date(),new ArrayList<>(description.subList(1,description.size())));
            referral.setReferralDescription(new ArrayList<>(List.of(description.get(0)))); referral.setStatus("OPEN"); referral.setMapIndex(0);
        }
        requiredNotifications.captureContent(referral);
        return officeReferralRepository.save(referral);
    }
    public List<OfficeReferral> createNewAdminReferralBulk(List<OfficeReferralRequest> officeReferralRequests) {
        if(canonical!=null)return canonical.atomic(()->officeReferralRequests.stream().map(this::prepareCreation).toList().stream().map(this::persistCreation).toList());
        List<OfficeReferral> punishmentResponse = new ArrayList<>();
        // Prepare the whole batch before persisting any referral or notification.
        List<OfficeReferral> prepared = officeReferralRequests.stream().map(this::prepareCreation).toList();
        for (OfficeReferral referral : prepared) {
            punishmentResponse.add(persistCreation(referral));
        }
        return punishmentResponse;
    }

    /** The discipline case owns the single CREATED intent for this incident. */
    public OfficeReferral recordIncident(OfficeReferralRequest request, Punishment incident) {
        var office = prepareCreation(request);
        office.setOfficeReferralId("level4-" + incident.getPunishmentId());
        office.setTimeCreated(incident.getTimeCreated());
        office.setInfractionName(incident.getInfractionName());
        office.setOriginalAuthorEmail(incident.getTeacherEmail());
        office.setResponsibleStaffEmail(office.getAdminEmail());
        if ("INITIAL".equals(incident.getIncidentKind()))
            office.setRequiredReflectionCaseId(incident.getPunishmentId());
        return mongoTemplate.insert(office);
    }

    public OfficeReferral createEscalation(OfficeReferralRequest request, String punishmentId) {
        var office = prepareCreation(request);
        office.setRequiredReflectionCaseId(punishmentId);
        if (office.getOfficeReferralId() == null) {
            // Preserve idempotency even when notification intents are turned off.
            office.setOfficeReferralId("level4-" + punishmentId);
        }
        var previous = requiredNotifications.existingCreation(office.getOfficeReferralId(), OfficeReferral.class);
        return previous != null ? previous : (OfficeReferral) requiredNotifications.saveCreated(office);
    }

    public OfficeReferral createNewOfficeReferral(OfficeReferralRequest officeReferralRequest) {
        if(canonical!=null)return canonical.atomic(()->persistCreation(prepareCreation(officeReferralRequest)));
        return persistCreation(prepareCreation(officeReferralRequest));
    }

    private OfficeReferral prepareCreation(OfficeReferralRequest officeReferralRequest) {
        LocalDate now = LocalDate.now();

        Student findMe = canonical==null?studentRepository.findByStudentEmailIgnoreCase(officeReferralRequest.getStudentEmail()):canonical.student(officeReferralRequest.getStudentEmail());
        if (findMe == null) {
            throw new org.springframework.security.access.AccessDeniedException("Access denied");
        }

        String actor = userContextService.getCurrentStaffEmail();
        userContextService.requireStaffInStudentSchool(actor, findMe);
        if (!userContextService.hasIndependentStudentAccess(actor, findMe))
            throw new org.springframework.security.access.AccessDeniedException("Access denied");
        if(canonical!=null){canonical.staff();canonical.prepare(com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE,findMe);if(officeReferralRequest.getTeacherEmail()!=null && !officeReferralRequest.getTeacherEmail().isBlank() && !actor.equalsIgnoreCase(officeReferralRequest.getTeacherEmail()))throw new org.springframework.security.access.AccessDeniedException("Access denied");}
        officeReferralRequest.setTeacherEmail(actor);

        Optional<School> ourSchoolOpt = canonical==null?schoolRepository.findBySchoolNameIgnoreCase(findMe.getSchool()):Optional.of(canonical.school());

        School ourSchool = ourSchoolOpt.orElseThrow(() ->
                new IllegalStateException("School not found: " + findMe.getSchool())
        );

        String managedId = null;
        if(canonical!=null || requiredNotifications.isEnabled()) {
            managedId = requiredNotifications.creationId("office", findMe.getStudentEmail(),java.util.Arrays.asList(
                    officeReferralRequest.getReferralCode(),officeReferralRequest.getClassPeriod(),officeReferralRequest.getReferralDescription(),officeReferralRequest.getCurrency()));
        }
        OfficeReferral request = new OfficeReferral();
        request.setAdminEmail(findMe.getAdminEmail());
        request.setStudentEmail(findMe.getStudentEmail());
        request.setTeacherEmail(officeReferralRequest.getTeacherEmail());
        request.setClassPeriod(officeReferralRequest.getClassPeriod());
        request.setSchool(ourSchool.getSchoolName());
        request.setStatus("OPEN");
        request.setTimeCreated(now);
        request.setReferralDescription(officeReferralRequest.getReferralDescription());
        request.setInfractionLevel("4");
        request.setReferralCode(officeReferralRequest.getReferralCode());

        if (managedId != null) request.setOfficeReferralId(managedId);
        if(canonical!=null){var existing=requiredNotifications.existingCreation(request.getOfficeReferralId(),OfficeReferral.class);if(existing!=null)return existing;canonical.bindNew(request);}
        return request;
    }

    private OfficeReferral persistCreation(OfficeReferral request) {
        if (canonical!=null || requiredNotifications.isEnabled()) {
            OfficeReferral existing = requiredNotifications.existingCreation(request.getOfficeReferralId(), OfficeReferral.class);
            if (existing != null) return existing;
            return (OfficeReferral) requiredNotifications.saveCreated(request);
        }
        return officeReferralRepository.save(request);
    }

    public OfficeReferral updateMapIndex(String id, int index) {
        throw new IllegalArgumentException("Office referrals are handled by the principal and have no student assignment");
    }

    public OfficeReferral rejectAnswers(String referralId) throws MessagingException {
        throw new IllegalArgumentException("Office referrals have no student assignment to reject; review the referral with the principal");
    }

    public List<OfficeReferral> findAll() {
        return canonical==null?officeReferralRepository.findAll():scoped(new Criteria());
    }

    // Methods that Need Global Filters Due for schools
    public List<OfficeReferral> findAllSchool() {
        return officeReferralUtils.fetchOfficeReferralsByArchivedAndSchool(false);
    }

    public List<OfficeReferral> findByAdminEmail(String adminEmail) {
        return canonical==null?officeReferralRepository.findByAdminEmail(adminEmail):scoped(Criteria.where("adminEmail").regex(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess.exact(adminEmail)));
    }

    public List<OfficeReferral> findByStudentEmail(String studentEmail) {
        return canonical==null?officeReferralRepository.findByStudentEmailIgnoreCase(studentEmail):scoped(Criteria.where("studentEmail").regex(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess.exact(studentEmail)));
    }

    public List<OfficeReferral> findByLoggedInStudent() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) {
            throw new IllegalStateException("No authenticated user found");
        }

        Student findMe = canonical==null?studentRepository.findByStudentEmailIgnoreCase(authentication.getName()):canonical.student(authentication.getName());
        if (findMe == null) {
            throw new IllegalStateException("Student not found: " + authentication.getName());
        }

        return canonical==null?officeReferralRepository.findByStudentEmailIgnoreCase(findMe.getStudentEmail()):scoped(Criteria.where("studentEmail").regex(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess.exact(findMe.getStudentEmail())));
    }

    public record Intervention(LocalDate date, String level, String incident, String assignmentState,
                               String resolution) {}
    public record ReviewEvent(String reviewer, java.time.Instant reviewedAt, String outcome, String feedback) {}
    public record OfficeReview(String student, String studentEmail, String teacherEmail, LocalDate date,
                               String officeCode, String infraction, String level, String incident,
                               List<String> additionalEntries, List<Intervention> history,
                               String reflectionStatus, String reflectionCaseId, String closureBlock,
                               List<ReviewEvent> reviews, String status,
                               String closedBy, LocalDate closedOn, String remediation, String closedExplanation) {}

    private static String first(List<String> descriptions) {
        return descriptions == null || descriptions.isEmpty() ? null : descriptions.get(0);
    }

    private Query studentCases(OfficeReferral office) {
        var query = canonical == null ? Query.query(Criteria.where("school").is(office.getSchool())) : canonical.query();
        query.addCriteria(Criteria.where("studentEmail").is(office.getStudentEmail()).and("archived").ne(true));
        query.fields().exclude("answerHistory").exclude("assignmentWork.answers").exclude("assignmentWork.submissions")
                .exclude("reflectionWork.answers").exclude("reflectionWork.submissions.answers")
                .exclude("reflectionWork.submissions.template");
        return query;
    }

    private record Requirement(Punishment linked, String block) {}
    private static final String CONFIGURATION =
            "Required reflection unavailable. Ask school support to verify the case link and approved Level 4 template.";

    private Requirement requirement(OfficeReferral office) {
        // Pre-marker escalations already carry the reverse link. Include archived links so
        // missing or inaccessible work cannot turn a required case into a direct referral.
        var query = canonical == null ? new Query() : canonical.query();
        query.addCriteria(Criteria.where("reflectionOfficeId").is(office.getOfficeReferralId())).limit(2);
        query.fields().exclude("reflectionWork.answers").exclude("reflectionWork.submissions.answers")
                .exclude("reflectionWork.submissions.template").exclude("answerHistory");
        var links = mongoTemplate.find(query, Punishment.class);
        var expected = office.getRequiredReflectionCaseId();
        if (links.isEmpty() && expected == null) return new Requirement(null, null);
        if (links.size() != 1) return new Requirement(null, CONFIGURATION);
        var p = links.get(0);
        if ((expected != null && !expected.equals(p.getPunishmentId()))
                || !"4".equals(p.getInfractionLevel())
                || !java.util.Objects.equals(p.getTenantSchoolId(), office.getTenantSchoolId())
                || !java.util.Objects.equals(p.getSchool(), office.getSchool())
                || !java.util.Objects.equals(p.getStudentEmail(), office.getStudentEmail())
                || !java.util.Objects.equals(p.getTeacherEmail(), office.getTeacherEmail())
                || !access.canReadCase(p)) return new Requirement(null, CONFIGURATION);
        if (expected == null && "SUBSEQUENT".equals(p.getIncidentKind())) return new Requirement(p, null);
        if (ReflectionPolicy.approved(p)) return new Requirement(p, null);
        var work = p.getReflectionWork();
        if (p.isArchived() || work == null || work.getTemplate() == null || "UNAVAILABLE".equals(work.getState())
                || "COMPLETED".equals(work.getState())) return new Requirement(p, CONFIGURATION);
        if (!reflectionsEnabled) return new Requirement(p,
                "Reflection review is disabled. Ask school support to restore access before closing this referral.");
        return new Requirement(p, "The originating teacher or a school administrator must approve the reflection before closure.");
    }

    private void requireClosureEligible(OfficeReferral office, String remediation) {
        var rule = requirement(office);
        if (rule.block() != null) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, rule.block());
        if (rule.linked() != null && (remediation == null || remediation.isBlank()))
            throw new IllegalArgumentException("Record administrator remediation before closing this Level 4 referral.");
    }

    public OfficeReview review(String id) {
        access.requireAdmin();
        var office = findByReferralId(id);
        if (!access.canReadOffice(office)) throw new AccessDeniedException("Access denied");
        var student = canonical == null ? studentRepository.findByStudentEmailIgnoreCase(office.getStudentEmail())
                : canonical.student(office.getStudentEmail());
        var name = student == null ? null : java.util.stream.Stream.of(student.getFirstName(), student.getLastName())
                .filter(org.springframework.util.StringUtils::hasText).collect(Collectors.joining(" "));
        var descriptions = office.getReferralDescription();
        var extras = descriptions != null && descriptions.size() > 1
                ? descriptions.subList(1, descriptions.size()) : List.<String>of();
        var rule = requirement(office);
        var linked = rule.linked();
        var history = new ArrayList<Intervention>();
        var reviews = new ArrayList<ReviewEvent>();
        if (linked != null) {
            if (linked.getTimeCreated() != null && linked.getInfractionName() != null) {
                var prior = studentCases(office).addCriteria(Criteria.where("infractionName").is(linked.getInfractionName())
                        .and("infractionLevel").in("1", "2", "3").and("status").is("CLOSED")
                        .and("timeClosed").lte(linked.getTimeCreated()));
                prior.with(org.springframework.data.domain.Sort.by("timeClosed").descending());
                for (var item : mongoTemplate.find(prior, Punishment.class)) {
                    if (!access.canReadCase(item)) continue;
                    var work = item.getAssignmentWork();
                    var resolution = work == null ? null : work.getRestorativeResolution();
                    history.add(new Intervention(item.getTimeClosed(), item.getInfractionLevel(),
                            first(item.getInfractionDescription()), work == null ? null : work.getState(),
                            resolution == null ? item.getClosedExplanation() : resolution.reason()));
                }
            }
            var work = linked.getReflectionWork();
            if (work != null && work.getSubmissions() != null)
                for (var submission : work.getSubmissions())
                    if (submission.getReviewedAt() != null)
                        reviews.add(new ReviewEvent(submission.getReviewer(), submission.getReviewedAt(),
                                submission.getOutcome(), submission.getFeedback()));
        }
        return new OfficeReview(name, office.getStudentEmail(), office.getTeacherEmail(), office.getTimeCreated(),
                office.getReferralCode() == null ? null : office.getReferralCode().getCodeName(),
                linked == null ? office.getInfractionName() : linked.getInfractionName(),
                linked == null ? null : linked.getInfractionLevel(), first(descriptions), extras, history,
                linked == null ? null : linked.isOptionalReflection() ? "OPTIONAL_" + linked.getReflectionStatus() : linked.getReflectionStatus(),
                linked != null && linked.getReflectionWork() != null && reflectionsEnabled && !linked.isArchived() ? linked.getPunishmentId() : null,
                rule.block(), reviews, office.getStatus(),
                office.getClosedBy(), office.getTimeClosed(), office.getRemediation(), office.getClosedExplanation());
    }

    public OfficeReferral findByReferralId(String referralId) throws ResourceNotFoundException {
        OfficeReferral fetchData = canonical==null?officeReferralRepository.findByOfficeReferralId(referralId):canonical.record(referralId,OfficeReferral.class,com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE);
        if (fetchData == null || fetchData.isArchived()) {
            throw new ResourceNotFoundException("No referrals with that ID exist");
        }


        return fetchData;
    }

    public OfficeReferralResponse closeByReferralId(OfficeReferralCloseRequest request) throws ResourceNotFoundException {
        if(canonical!=null){canonical.admin();return canonical.atomic(()->{
            var checked=canonical.record(request.getId(),OfficeReferral.class,com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE);canonical.student(checked.getStudentEmail());
            if(checked.isArchived())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Archived referrals cannot be closed");
            var response=new OfficeReferralResponse();response.setOfficeReferral(managedChange(request.getId(),"CLOSED",request.getComment()));return response;
        });}
        OfficeReferral checked=canonical==null?officeReferralRepository.findByOfficeReferralId(request.getId()):canonical.record(request.getId(),OfficeReferral.class,com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE);
        if(checked==null) throw new ResourceNotFoundException("Case not found");
        userContextService.requireAdministratorInSchool(checked.getSchool());
        requiredNotifications.requireActionAccess(checked,"CLOSED");
        if("CLOSED".equals(checked.getStatus())) {
            var response=new OfficeReferralResponse(); response.setOfficeReferral(checked); return response;
        }
        if(requiredNotifications.isEnabled()) {
            OfficeReferralResponse response=new OfficeReferralResponse(); response.setOfficeReferral(managedChange(request.getId(),"CLOSED",request.getComment())); return response;
        }
        OfficeReferral findMe = checked;

        if (findMe == null) {
            throw new ResourceNotFoundException("Office Referral not found for ID: " + request.getId());
        }

        requireClosureEligible(findMe, request.getComment());
        findMe.setStatus("CLOSED");
        findMe.setClosedBy(userContextService.getCurrentStaffEmail());
        findMe.setTimeClosed(LocalDate.now());

        if (request.getComment() != null && !request.getComment().isBlank())
            findMe.setRemediation(request.getComment());

        officeReferralRepository.save(findMe);
        OfficeReferralResponse referralResponse = new OfficeReferralResponse();
        referralResponse.setOfficeReferral(findMe);

        return referralResponse;
    }

    public List<OfficeReferral> updateDescriptions() {
        if(canonical!=null)throw new org.springframework.security.access.AccessDeniedException("Legacy maintenance is unavailable");
        List<OfficeReferral> all = officeReferralRepository.findAll();
        List<OfficeReferral> saved = new ArrayList<>();
        for (OfficeReferral referral : all) {
            if (referral.getReferralDescription() != null && referral.getReferralDescription().size() > 1) {
                referral.getReferralDescription().remove(0);
                officeReferralRepository.save(referral);
                saved.add(referral);
            }
        }
        return saved;
    }

    public OfficeReferralResponse submitByReferralId(String referralId) throws ResourceNotFoundException {
        throw new IllegalArgumentException("Office referrals have no student assignment; contact the principal");
    }

    public List<TeacherDTO> getTeacherResponse(List<OfficeReferral> referralList) {
        if (referralList == null || referralList.isEmpty()) {
            return new ArrayList<>();
        }

        // Extract student emails from the given punishmentList
        List<String> studentEmails = referralList.stream()
                .map(OfficeReferral::getStudentEmail)
                .collect(Collectors.toList());

        Aggregation aggregation = newAggregation(
                match(canonical==null?Criteria.where("studentEmail").in(studentEmails):Criteria.where("tenantSchoolId").is(canonical.tenant()).and("_id").in(referralList.stream().filter(r->canonical.canReadRecord(r,com.reps.demogcloud.services.tenancy.CanonicalCoreWorkflows.Kind.OFFICE)).map(OfficeReferral::getOfficeReferralId).toList())),
                canonical==null?lookup("students", "studentEmail", "studentEmail", "studentInfo"):canonical.studentLookup("studentInfo"),
                unwind("studentInfo"),
                project()
                        .and("studentInfo.studentEmail").as("studentEmail")
                        .and("studentInfo.firstName").as("studentFirstName")
                        .and("studentInfo.lastName").as("studentLastName")
                        .and("infractionName").as("infractionName")
                        .and("timeCreated").as("timeCreated")
                        .and("timeClosed").as("timeClosed")
                        .and("referralDescription").as("infractionDescription")
                        .and("classPeriod").as("classPeriod")
                        .and("teacherEmail").as("teacherEmail")
                        .and("status").as("status")
                        .and("infractionLevel").as("infractionLevel")
                        .andExclude("_id")
        );

        AggregationResults<TeacherDTO> results =
                mongoTemplate.aggregate(aggregation, "OfficeReferrals", TeacherDTO.class);

        return results.getMappedResults();
    }
}
