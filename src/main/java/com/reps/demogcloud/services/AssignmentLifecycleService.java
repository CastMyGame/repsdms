package com.reps.demogcloud.services;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.reps.demogcloud.data.PunishRepository;
import com.reps.demogcloud.models.assignments.*;
import com.reps.demogcloud.models.punishment.Punishment;
import com.reps.demogcloud.services.email.RequiredNotificationService;
import lombok.*;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;

@Service @RequiredArgsConstructor
public class AssignmentLifecycleService {
    private final WorkflowAccessService access;
    private final UserContextService users;
    private final AssignmentResolver resolver;
    private final PunishRepository cases;
    private final MongoTemplate mongo;
    private final RequiredNotificationService notifications;

    @Value("${reps.assignments.guided-enabled:false}")
    private boolean guidedEnabled;

    @Value("${reps.assignments.custom-authoring-enabled:false}")
    private boolean customAuthoringEnabled;

    @Data public static class Command {
        private long version;
        private String actionId;
        private Map<String,AssignmentWork.Answer> answers;
        private String currentQuestionId;
        private String decision;
        private String feedback;
        private String templateId;
        private boolean confirmRestart;
        @JsonInclude(JsonInclude.Include.NON_NULL) private String guidedAction;
        @JsonInclude(JsonInclude.Include.NON_NULL) private Integer attempt;
        @JsonInclude(JsonInclude.Include.NON_NULL) private GuidedAttempt.Step guidedStep;
        @JsonInclude(JsonInclude.Include.NON_NULL) private String optionId;
        @JsonInclude(JsonInclude.Include.NON_NULL) private String viewerId;
        @JsonInclude(JsonInclude.Include.NON_NULL) private Boolean confirmResolution;
    }
    public record View(String caseId, String caseStatus, boolean available, boolean recoveryRequired, AssignmentWork work,
                       List<String> originalRecord, Map<Date,List<String>> legacyAnswerHistory, GuidedLearning.View guided,
                       boolean canResolveRestoratively, RecoveryChoice recovery) {}
    public record RecoveryChoice(String category, String level, String originalId, String releaseId) {}

    private boolean mayRecover(Punishment p) {
        return !p.isArchived() && "OPEN".equals(p.getStatus()) && p.getReflectionOfficeId() == null
                && p.getReflectionWork() == null && p.getInfractionLevel() != null
                && p.getInfractionLevel().matches("[123]") && text(p.getInfractionName())
                && !com.reps.demogcloud.models.enums.InfractionType.isSpecialCase(p.getInfractionName())
                && (access.hasCurrentRole("ADMIN") || recordedTeacher(p));
    }

    private RecoveryChoice choices(Punishment p) {
        String original = null;
        if (text(p.getAssignmentTemplateId())) {
            try {
                var t = resolver.pinned(p.getAssignmentTemplateId(),p);
                if (t != null && (customAuthoringEnabled || AssignmentResolver.isRepsDefault(t)) && p.getInfractionName().equals(t.getInfractionName())
                        && p.getInfractionLevel().equals(Integer.toString(t.getLevel()))) original = t.getId();
            } catch (IllegalArgumentException unavailable) { /* Never guess an old template by name. */ }
        }
        var release = guidedEnabled ? resolver.activeRecovery(p) : null;
        return new RecoveryChoice(p.getInfractionName(), p.getInfractionLevel(), original,
                release == null ? null : release.getId());
    }
    private static ResponseStatusException conflict() { return new ResponseStatusException(HttpStatus.CONFLICT,"Assignment changed. Reload before editing; your draft has not been discarded."); }
    private static boolean text(String value) { return value!=null && !value.isBlank(); }
    private AssignmentWork work(Punishment p) {
        if ("CFR".equals(p.getStatus()))
            return AssignmentWork.unavailable("A CFR record does not have separate assignment work.");
        if(com.reps.demogcloud.models.enums.InfractionType.isSpecialCase(p.getInfractionName()))
            return AssignmentWork.unavailable("This case does not use a disciplinary assignment template");
        if(stored(p)!=null) return AssignmentWork.copy(stored(p),AssignmentWork.class);
        if(!"OPEN".equals(p.getStatus())) return AssignmentWork.unavailable("Legacy case history is preserved. Staff must review this case before changing assignment work.");
        if(p.getMapIndex()!=0 || p.getAnswerHistory()!=null && !p.getAnswerHistory().isEmpty())
            return AssignmentWork.unavailable("Legacy progress/submissions need staff-confirmed recovery. Existing history is preserved.");
        if(!text(p.getAssignmentTemplateId())) return AssignmentWork.unavailable("No original template binding was saved. Staff must explicitly attach an assignment.");
        var template = resolver.pinned(p.getAssignmentTemplateId(), p);
        if (GuidedQuestionBank.usesBank(template)) return AssignmentWork.unavailable("The original question selection was not saved. Staff must explicitly attach an assignment.");
        return AssignmentWork.assigned(template);
    }
    private com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess canonical;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setCanonicalWorkflowAccess(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess value){canonical=value;}
    @Value("${reps.assignments.reflections-enabled:false}")
    private boolean reflectionsEnabled;

    public record ReflectionTask(String punishmentId, String studentEmail, String infractionName,
                                 String state, String officeId, String officeStatus, boolean historicalException, boolean optional, long version) {}

    private boolean participant(Punishment p) {
        if (!reflectionsEnabled) return false;
        if (users.isCurrentUserStudent()) return users.getCurrentUserEmail().equalsIgnoreCase(p.getStudentEmail());
        return access.hasCurrentRole("ADMIN") || recordedTeacher(p);
    }

    private String officeStatus(Punishment p) {
        if (!text(p.getReflectionOfficeId())) return "UNKNOWN";
        var query = canonical == null ? Query.query(Criteria.where("school").is(p.getSchool())) : canonical.query();
        query.addCriteria(Criteria.where("_id").is(p.getReflectionOfficeId()).and("studentEmail").is(p.getStudentEmail()));
        var office = mongo.findOne(query, com.reps.demogcloud.models.officeReferral.OfficeReferral.class);
        if (office == null || !access.canReadOffice(office)
                || office.getRequiredReflectionCaseId() != null && !office.getRequiredReflectionCaseId().equals(p.getPunishmentId()))
            return "UNKNOWN";
        return office.getStatus() == null ? "UNKNOWN" : office.getStatus();
    }

    public List<ReflectionTask> reflections(boolean history) {
        if (!reflectionsEnabled) return List.of();
        var query = canonical == null ? Query.query(Criteria.where("school").is(users.getCurrentUserSchool())) : canonical.query();
        query.addCriteria(Criteria.where("reflectionOfficeId").ne(null));
        if (!history) query.addCriteria(Criteria.where("archived").ne(true));
        if (users.isCurrentUserStudent()) query.addCriteria(Criteria.where("studentEmail").is(users.getCurrentUserEmail()));
        else if (!access.hasCurrentRole("ADMIN")) query.addCriteria(Criteria.where("teacherEmail").is(users.getCurrentStaffEmail()));
        query.fields().exclude("reflectionWork.answers").exclude("reflectionWork.submissions.answers")
                .exclude("reflectionWork.submissions.template").exclude("reflectionWork.submissions.feedback")
                .exclude("reflectionWork.feedback");
        var tasks = new ArrayList<ReflectionTask>();
        for (var p : mongo.find(query, Punishment.class)) {
            if (p.getReflectionWork() == null || !participant(p) || !access.canReadCase(p)) continue;
            String status = officeStatus(p);
            if (!Set.of("OPEN", "PENDING", "CLOSED").contains(status)) continue;
            boolean finished = p.isOptionalReflection()
                    ? Set.of("COMPLETED", "DECLINED", "DISMISSED").contains(p.getReflectionWork().getState())
                    : "CLOSED".equals(status);
            if (history != finished) continue;
            tasks.add(new ReflectionTask(p.getPunishmentId(), p.getStudentEmail(), p.getInfractionName(),
                    p.getReflectionWork().getState(), p.getReflectionOfficeId(), status,
                    history && !p.isOptionalReflection() && !ReflectionPolicy.approved(p), p.isOptionalReflection(), p.getReflectionWork().getVersion()));
        }
        tasks.sort(java.util.Comparator.comparing(task -> !"SUBMITTED".equals(task.state())));
        return tasks;
    }

    private static AssignmentWork stored(Punishment p) {
        return p.getReflectionWork() == null ? p.getAssignmentWork() : p.getReflectionWork();
    }

    // The discipline ledger stays closed. The assignment view follows only the student's work.
    private static String workStatus(Punishment p) {
        if (p.getReflectionWork() == null) return p.getStatus();
        return switch (p.getReflectionWork().getState()) {
            case "SUBMITTED" -> "PENDING";
            case "DECLINED", "DISMISSED", "COMPLETED", "UNAVAILABLE" -> "CLOSED";
            default -> "OPEN";
        };
    }

    public View view(String id) {
        var p=access.requireCase(id);
        if (p.getReflectionWork() != null && !participant(p)) throw new org.springframework.security.access.AccessDeniedException("Access denied");
        AssignmentWork w;
        try { w=work(p); }
        catch(IllegalArgumentException missing) { w=AssignmentWork.unavailable(missing.getMessage()); }
        boolean available=w.getTemplate()!=null && !"UNAVAILABLE".equals(w.getState());
        if(available && (!Objects.equals(w.getTemplate().getId(),p.getAssignmentTemplateId()) || !resolver.belongs(w.getTemplate(),p)))
            throw new org.springframework.security.access.AccessDeniedException("Access denied");
        // Submitted work is reviewed against its original snapshot, even if its catalog entry was retired.
        if(p.getReflectionWork()==null && available && !Set.of("SUBMITTED","COMPLETED","STAFF_RESOLVED").contains(w.getState())) try { resolver.pinned(p.getAssignmentTemplateId(),p); }
        catch(IllegalArgumentException missing) { available=false; w.setUnavailableReason(missing.getMessage()); }
        GuidedLearning.View guided = null;
        if (available && w.getTemplate().getGuidedFormatVersion() != null && w.getRestorativeResolution() == null) {
            if (guidedEnabled) guided = GuidedLearning.view(w);
            else { available = false; w.setUnavailableReason("Guided learning is unavailable in this environment."); }
        }
        if (p.getReflectionWork() != null && !users.isCurrentUserStudent()
                && !Set.of("SUBMITTED", "COMPLETED").contains(w.getState())) {
            // Keep unfinished edits private. Earlier submitted versions remain reviewable.
            w.setAnswers(new LinkedHashMap<>());
        }
        return new View(id,workStatus(p),available,stored(p)==null && (p.getMapIndex()!=0 || p.getAnswerHistory()!=null && !p.getAnswerHistory().isEmpty()),w,
                p.getInfractionDescription()==null?List.of():p.getInfractionDescription(),p.getAnswerHistory()==null?Map.of():p.getAnswerHistory(),guided,
                available && eligibleForResolution(p, w) && recordedTeacher(p),
                !available && (stored(p) == null || "UNAVAILABLE".equals(stored(p).getState())) && !users.isCurrentUserStudent() && mayRecover(p) ? choices(p) : null);
    }
    private void staff(Punishment p) {
        access.requireStaff();
        // Same persisted participant/admin policy as case communications, independent of email gates.
        notifications.requireActionAccess(p,"CLOSED");
    }

    private boolean recordedTeacher(Punishment p) {
        return access.hasCurrentRole("TEACHER") && text(p.getTeacherEmail())
                && p.getTeacherEmail().equalsIgnoreCase(users.getCurrentStaffEmail());
    }

    private boolean eligibleForResolution(Punishment p, AssignmentWork work) {
        var template = work.getTemplate();
        return p.getAssignmentWork() != null && !p.isArchived() && "OPEN".equals(p.getStatus())
                && Set.of("ASSIGNED", "IN_PROGRESS", "REJECTED").contains(work.getState())
                && template.getLevel() >= 1 && template.getLevel() <= 3
                && Integer.toString(template.getLevel()).equals(p.getInfractionLevel())
                && (template.getGuidedFormatVersion() == null ? completesAutomatically(p, work) : guidedEnabled);
    }
    private static String digest(String operation,Command c) {
        try {
            var mapper=new com.fasterxml.jackson.databind.ObjectMapper().configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true);
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(List.of(operation,c))));
        } catch(Exception e) { throw new IllegalArgumentException("Invalid assignment command"); }
    }
    private static boolean repeated(AssignmentWork w,Command c,String digest) {
        if(w!=null && Objects.equals(w.getLastActionId(),c.getActionId())) {
            if(!Objects.equals(w.getLastActionDigest(),digest)) throw conflict();
            return true;
        }
        return false;
    }
    public View change(String id,String operation,Command c) {
        if(canonical!=null && !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())return canonical.atomic(()->change(id,operation,c));
        if(canonical!=null){var target=canonical.student(access.requireCase(id).getStudentEmail());com.reps.demogcloud.services.tenancy.CanonicalAuthorizationFence.student(mongo,target,canonical.tenant());}
        var p=access.requireCase(id);
        boolean reflection = p.getReflectionWork() != null;
        if (reflection) {
            if (!participant(p)) throw new org.springframework.security.access.AccessDeniedException("Access denied");
            if (!Set.of("save", "submit", "review", "accept", "decline", "dismiss").contains(operation)) throw conflict();
        }
        boolean offerAction = Set.of("accept", "decline", "dismiss").contains(operation);
        if (offerAction && (!reflection || !p.isOptionalReflection())) throw conflict();
        if(Set.of("save", "submit", "guided", "accept", "decline").contains(operation)) access.requireStudent(); else staff(p);
        if ("resolve".equals(operation) && !recordedTeacher(p)) throw new org.springframework.security.access.AccessDeniedException("Only the recorded teacher can resolve this assignment");
        if(c==null || c.getVersion()<0 || c.getActionId()==null || !c.getActionId().matches("[A-Za-z0-9_-]{16,80}"))
            throw new IllegalArgumentException("A valid assignment action identifier and version are required");
        if(c.getFeedback()!=null && c.getFeedback().length()>2000) throw new IllegalArgumentException("Feedback is too long");
        String fingerprint=digest(reflection || "bind".equals(operation) ? operation + ":" + users.getCurrentUserEmail() : operation,c);
        if(repeated(stored(p),c,fingerprint)) return view(id);
        if (reflection && !(p.isOptionalReflection() ? Set.of("OPEN", "PENDING", "CLOSED") : Set.of("OPEN", "PENDING")).contains(officeStatus(p)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active office referrals allow reflection changes.");
        if(p.isArchived() || "CLOSED".equals(workStatus(p)) || "CFR".equals(p.getStatus())) throw conflict();
        AssignmentWork w;
        try { w=work(p); }
        catch(IllegalArgumentException unavailable) {
            if(!"bind".equals(operation)) throw unavailable;
            w=AssignmentWork.unavailable("Original assignment unavailable; explicit recovery required");
        }
        if(w.getVersion()!=c.getVersion()) throw conflict();
        String event=null;
        Punishment.Recovery recovery = null;
        if (offerAction) {
            if (!"OFFERED".equals(w.getState()) || !w.getAnswers().isEmpty() || !w.getSubmissions().isEmpty()) throw conflict();
            w.setOfferDecisionBy(users.getCurrentUserEmail());
            w.setOfferDecisionAt(Instant.now());
            w.setState(switch (operation) {
                case "accept" -> "ASSIGNED";
                case "decline" -> "DECLINED";
                default -> "DISMISSED";
            });
        } else if("bind".equals(operation)) {
            if(com.reps.demogcloud.models.enums.InfractionType.isSpecialCase(p.getInfractionName())) throw conflict();
            if("SUBMITTED".equals(w.getState())) throw conflict();
            if(!c.isConfirmRestart()) throw new IllegalArgumentException("Explicit staff confirmation is required to attach/recover assignment work");
            if((p.getMapIndex()!=0 || p.getAnswerHistory()!=null && !p.getAnswerHistory().isEmpty() || "PENDING".equals(p.getStatus())) && !text(c.getFeedback()))
                throw new IllegalArgumentException("Explain why this legacy work needs recovery");
            if (!mayRecover(p)) throw new org.springframework.security.access.AccessDeniedException("Recovery requires the originating teacher or school administrator");
            if (view(id).available() || (stored(p) != null && !"UNAVAILABLE".equals(stored(p).getState()))) throw conflict();
            if (!text(c.getTemplateId())) throw new IllegalArgumentException("Select a recovery template");
            var choice = choices(p);
            boolean original = c.getTemplateId().equals(choice.originalId());
            boolean released = c.getTemplateId().startsWith(CurriculumPackage.PREFIX);
            if (released && !original && !c.getTemplateId().equals(choice.releaseId())) throw conflict();
            var template = original || released ? resolver.pinned(c.getTemplateId(), p) : access.requireTemplate(c.getTemplateId());
            if (!customAuthoringEnabled && !AssignmentResolver.isRepsDefault(template))
                throw new org.springframework.security.access.AccessDeniedException("Custom assignment attachment is unavailable in this environment");
            if (!text(c.getFeedback())) throw new IllegalArgumentException("Explain why a fresh attempt is needed");
            if (template.getGuidedFormatVersion() != null && !guidedEnabled) throw conflict();
            if(!template.isActive() || !resolver.belongs(template,p)
                    || !p.getInfractionName().equals(template.getInfractionName())
                    || !String.valueOf(template.getLevel()).equals(p.getInfractionLevel()))
                throw new IllegalArgumentException("Choose an active template for this case's infraction and level");
            recovery = new Punishment.Recovery(users.getCurrentStaffEmail(), Instant.now(), c.getFeedback().trim(),
                    c.getActionId(), p.getAssignmentTemplateId(), p.getMapIndex(), p.getAssignmentWork(),
                    template.getId(), released ? template.getId().substring(CurriculumPackage.PREFIX.length()).split(":",2)[0]
                            : "legacy:" + template.getId(), true);
            var replacement=AssignmentWork.assigned(template);
            replacement.setVersion(w.getVersion()); replacement.setSubmissions(new ArrayList<>(w.getSubmissions()));
            if(!w.getAnswers().isEmpty()) {
                var preserved=new AssignmentWork.Submission(); preserved.setId(c.getActionId()); preserved.setAnswers(w.getAnswers());
                preserved.setTemplate(w.getTemplate());
                preserved.setOutcome("RECOVERED_DRAFT"); preserved.setReviewedAt(Instant.now()); preserved.setReviewer(users.getCurrentStaffEmail());
                replacement.getSubmissions().add(preserved);
            }
            w=replacement; p.setAssignmentTemplateId(template.getId());
            // The staff recovery rationale is separate from student-facing feedback.
        } else {
            if(w.getTemplate()==null) throw new ResponseStatusException(HttpStatus.CONFLICT,w.getUnavailableReason());
            if(!Objects.equals(w.getTemplate().getId(),p.getAssignmentTemplateId()) || !resolver.belongs(w.getTemplate(),p))
                throw new org.springframework.security.access.AccessDeniedException("Access denied");
            if(!reflection && !"review".equals(operation)) resolver.pinned(p.getAssignmentTemplateId(),p); // Never substitute for an unavailable original.
            if ("resolve".equals(operation)) {
                if (!eligibleForResolution(p, w)) throw conflict();
                if (!Boolean.TRUE.equals(c.getConfirmResolution()) || !text(c.getFeedback())) {
                    throw new IllegalArgumentException("Confirm the restorative conversation and enter a resolution reason");
                }
                w.setRestorativeResolution(new AssignmentWork.RestorativeResolution(users.getCurrentStaffEmail(), Instant.now(), c.getFeedback().trim()));
                complete(p, w);
                w.setState("STAFF_RESOLVED");
                event = "CLOSED";
            } else if ("guided".equals(operation)) {
                if (!guidedEnabled || w.getTemplate().getGuidedFormatVersion() == null || !"OPEN".equals(p.getStatus())
                        || !Integer.toString(w.getTemplate().getLevel()).equals(p.getInfractionLevel())) throw conflict();
                if (!GuidedLearning.apply(w, c, Instant.now())) return view(id);
                if (w.getGuidedAttempt().getStep() == GuidedAttempt.Step.PASSED) {
                    complete(p, w);
                    event = "COMPLETED";
                } else w.setState("IN_PROGRESS");
            } else if (w.getTemplate().getGuidedFormatVersion() != null) {
                throw conflict();
            } else if("save".equals(operation) || "submit".equals(operation)) {
                if(!Set.of("ASSIGNED","IN_PROGRESS","REJECTED").contains(w.getState()) || !"OPEN".equals(workStatus(p))) throw conflict();
                validate(w.getTemplate(),c.getAnswers(),"submit".equals(operation));
                w.setAnswers(new LinkedHashMap<>(c.getAnswers()));
                if(text(c.getCurrentQuestionId()) && w.getTemplate().getQuestions().stream().noneMatch(q -> q.getId().equals(c.getCurrentQuestionId())))
                    throw new IllegalArgumentException("Unknown assignment question");
                w.setCurrentQuestionId(c.getCurrentQuestionId());
                if("submit".equals(operation)) {
                    var submission=new AssignmentWork.Submission(); submission.setId(c.getActionId()); submission.setSubmittedAt(Instant.now());
                    submission.setAnswers(AssignmentWork.copy(w,AssignmentWork.class).getAnswers());
                    submission.setTemplate(AssignmentWork.copy(w.getTemplate(),AssignmentTemplate.class));
                    if (!reflection && completesAutomatically(p, w)) {
                        submission.setOutcome("AUTO_COMPLETED");
                        complete(p, w);
                        event = "COMPLETED";
                    } else {
                        w.setState("SUBMITTED");
                        if (!reflection) p.setStatus("PENDING");
                        event = "SUBMITTED";
                    }
                    w.getSubmissions().add(submission);
                } else if(!"REJECTED".equals(w.getState())) w.setState("IN_PROGRESS");
            } else if("review".equals(operation)) {
                if(!"SUBMITTED".equals(w.getState()) || w.getSubmissions().isEmpty() || !"PENDING".equals(workStatus(p))) throw conflict();
                if(!Set.of("ACCEPT","REJECT").contains(Objects.toString(c.getDecision(),""))) throw new IllegalArgumentException("Choose ACCEPT or REJECT");
                if("REJECT".equals(c.getDecision()) && !text(c.getFeedback())) throw new IllegalArgumentException("Rejection feedback is required");
                if(c.getFeedback()!=null && c.getFeedback().length()>2000) throw new IllegalArgumentException("Feedback is too long");
                var submission=w.getSubmissions().get(w.getSubmissions().size()-1);
                submission.setReviewer(users.getCurrentStaffEmail()); submission.setReviewedAt(Instant.now()); submission.setFeedback(c.getFeedback());
                w.setFeedback(c.getFeedback());
                if("ACCEPT".equals(c.getDecision())) {
                    submission.setOutcome("ACCEPTED");
                    if (reflection) w.setState("COMPLETED");
                    else complete(p, w);
                    event = "CLOSED";
                } else {
                    submission.setOutcome("REJECTED"); w.setState("REJECTED"); if (!reflection) p.setStatus("OPEN"); event="REJECTED";
                }
            } else throw new IllegalArgumentException("Unknown assignment action");
        }
        if(w.getSubmissions().size()>100) throw new IllegalArgumentException("Assignment history limit reached; contact school support");
        w.setVersion(w.getVersion()+1); w.setLastActionId(c.getActionId()); w.setLastActionDigest(fingerprint); w.setSavedAt(Instant.now());
        try {
            if(new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsBytes(w).length>8_000_000)
                throw new IllegalArgumentException("Assignment history is too large; contact school support. Existing work is preserved.");
        } catch(com.fasterxml.jackson.core.JsonProcessingException invalid) { throw new IllegalArgumentException("Invalid assignment work"); }
        // Do not copy responses or review notes into discipline notifications.
        if (reflection) event = null;
        else p.setAssignmentWork(w);
        if(event!=null && notifications.isEnabled()) { notifications.prepare(p,event,c.getActionId(),null); notifications.captureContent(p); }
        var query=Query.query(Criteria.where("_id").is(id).and("revision").is(p.getRevision()));
        if(canonical!=null)query.addCriteria(Criteria.where("tenantSchoolId").is(canonical.tenant()));
        var update=new Update().set(reflection ? "reflectionWork" : "assignmentWork",w).set("assignmentTemplateId",p.getAssignmentTemplateId())
                .set("status",p.getStatus()).set("timeClosed",p.getTimeClosed()).set("closedTimes",p.getClosedTimes())
                .set("revision",p.getRevision()==null?0:p.getRevision()+1);
        if(event!=null && notifications.isEnabled()) update.set("requiredNotifications",p.getRequiredNotifications())
                .set("originalAuthorEmail",p.getOriginalAuthorEmail()).set("responsibleStaffEmail",p.getResponsibleStaffEmail())
                .set("conversationId",p.getConversationId());
        if (recovery != null) {
            query.addCriteria(Criteria.where("status").is("OPEN").and("archived").ne(true)
                    .and("assignmentRecoveries.actionId").ne(c.getActionId()));
            update.push("assignmentRecoveries", recovery).set("mapIndex", 0);
        }
        var saved=mongo.findAndModify(query,update,FindAndModifyOptions.options().returnNew(true),Punishment.class);
        if(saved==null) {
            var latest=canonical==null?cases.findById(id).orElseThrow(AssignmentLifecycleService::conflict):canonical.one(id,Punishment.class);
            if(!repeated(stored(latest),c,fingerprint)) throw conflict();
        }
        return view(id);
    }

    private static boolean completesAutomatically(Punishment punishment, AssignmentWork work) {
        var template = work.getTemplate();
        var policy = template.getCompletionPolicy();
        return policy != AssignmentTemplate.CompletionPolicy.STAFF_REVIEW
                && template.getLevel() >= 1 && template.getLevel() <= 3
                && Integer.toString(template.getLevel()).equals(punishment.getInfractionLevel())
                && template.getQuestions().stream().allMatch(q -> q.getType() == AssignmentTemplate.QuestionType.READING_MC)
                && template.getQuestions().stream().anyMatch(AssignmentTemplate.TemplateQuestion::isRequired)
                // Preserve review for legacy work that has already entered that workflow.
                && (policy != null || (work.getSubmissions().isEmpty() && !"REJECTED".equals(work.getState())));
    }

    private static void complete(Punishment punishment, AssignmentWork work) {
        work.setState("COMPLETED");
        punishment.setStatus("CLOSED");
        punishment.setTimeClosed(java.time.LocalDate.now());
        punishment.setClosedTimes(punishment.getClosedTimes() + 1);
    }

    public static void validate(AssignmentTemplate template,Map<String,AssignmentWork.Answer> answers,boolean submitting) {
        if(answers==null || answers.size()>200) throw new IllegalArgumentException("Invalid assignment answers");
        try {
            if(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(answers).length>65536)
                throw new IllegalArgumentException("Assignment draft is too large");
        } catch(com.fasterxml.jackson.core.JsonProcessingException invalid) { throw new IllegalArgumentException("Invalid assignment answers"); }
        var known=new HashSet<String>(); for(var q:template.getQuestions()) known.add(q.getId());
        if(!known.containsAll(answers.keySet())) throw new IllegalArgumentException("Unknown answer question");
        for(var q:template.getQuestions()) {
            String questionLabel="Question "+(template.getQuestions().indexOf(q)+1)+": ";
            var a=answers.get(q.getId());
            if(a==null) { if(submitting && q.isRequired()) throw new IllegalArgumentException(questionLabel+"complete the required answer"); continue; }
            if(a.getText()!=null && a.getText().length()>20000 || a.getRetryText()!=null && a.getRetryText().length()>20000)
                throw new IllegalArgumentException("Answer is too long");
            if(q.getType()==AssignmentTemplate.QuestionType.EXPLORATORY_OPEN) {
                int length=a.getText()==null?0:a.getText().trim().length();
                if(submitting && (q.isRequired() && length==0 || length>0 && (q.getMinLength()!=null && length<q.getMinLength() || q.getMaxLength()!=null && length>q.getMaxLength())))
                    throw new IllegalArgumentException(questionLabel+"a required written answer is missing or outside its length limits");
            } else {
                var ids=a.getOptionIds()==null?List.<String>of():a.getOptionIds();
                var options=q.getOptions()==null?List.<AssignmentTemplate.AnswerOption>of():q.getOptions();
                var valid=options.stream().map(AssignmentTemplate.AnswerOption::getId).toList();
                if(ids.size()>valid.size() || new HashSet<>(ids).size()!=ids.size() || !valid.containsAll(ids)
                        || q.getSelectionMode()!=AssignmentTemplate.SelectionMode.MULTIPLE && ids.size()>1)
                    throw new IllegalArgumentException("Invalid answer selection");
                if(submitting && q.isRequired() && ids.isEmpty()) throw new IllegalArgumentException(questionLabel+"choose a required answer");
                if(submitting && q.getType()==AssignmentTemplate.QuestionType.READING_MC && (q.isRequired() || !ids.isEmpty())) {
                    var correct=options.stream().filter(AssignmentTemplate.AnswerOption::isCorrect).map(AssignmentTemplate.AnswerOption::getId).collect(java.util.stream.Collectors.toSet());
                    boolean passed=q.getSelectionMode()!=AssignmentTemplate.SelectionMode.MULTIPLE ? ids.size()==1 && correct.contains(ids.get(0))
                            : q.getGradingMode()==AssignmentTemplate.GradingMode.ANY_CORRECT ? ids.stream().anyMatch(correct::contains) : !correct.isEmpty() && correct.equals(new HashSet<>(ids));
                    if(!passed && !retry(q,a)) {
                        var retry = q.getRetry();
                        boolean copyText = retry != null && retry.isEnabled() && text(retry.getTextToCopy());
                        throw new IllegalArgumentException(questionLabel+(copyText
                                ? "review your answer or complete the Reading retry copy-text exercise, then submit again."
                                : "review the reading and choose another answer, then submit again."));
                    }
                }
            }
        }
    }
    private static boolean retry(AssignmentTemplate.TemplateQuestion q,AssignmentWork.Answer a) {
        var retry=q.getRetry();
        if(retry==null || !retry.isEnabled() || !text(retry.getTextToCopy()) || !text(a.getRetryText())) return false;
        // Preserve the existing student retry rule: case/punctuation-normalized word coverage.
        String punctuation="[.,/#!$%^&*;:{}=\\-_`~()]";
        var expected=Arrays.stream(retry.getTextToCopy().replaceAll(punctuation,"").toLowerCase(Locale.ROOT).trim().split("\\s+"))
                .filter(word -> !word.isBlank()).toList();
        var actual=new HashSet<>(Arrays.asList(a.getRetryText().replaceAll(punctuation,"").toLowerCase(Locale.ROOT).trim().split("\\s+")));
        int threshold=retry.getRequiredAccuracyPercent()==null?80:retry.getRequiredAccuracyPercent();
        return !expected.isEmpty() && threshold>=0 && threshold<=100 &&
                100.0*expected.stream().filter(actual::contains).count()/expected.size()>=threshold;
    }
}
