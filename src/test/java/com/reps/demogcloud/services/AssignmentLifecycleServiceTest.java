package com.reps.demogcloud.services;

import com.reps.demogcloud.data.PunishRepository;
import com.reps.demogcloud.models.assignments.*;
import com.reps.demogcloud.models.punishment.Punishment;
import com.reps.demogcloud.services.email.RequiredNotificationService;
import org.junit.jupiter.api.*;
import org.springframework.data.mongodb.core.*;
import org.springframework.data.mongodb.core.query.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Mock Mongo CAS, not a claim of real MongoDB execution. */
class AssignmentLifecycleServiceTest {
    WorkflowAccessService access=mock(WorkflowAccessService.class);
    UserContextService users=mock(UserContextService.class);
    AssignmentResolver resolver=mock(AssignmentResolver.class);
    PunishRepository repository=mock(PunishRepository.class);
    MongoTemplate mongo=mock(MongoTemplate.class);
    RequiredNotificationService notifications=mock(RequiredNotificationService.class);
    AssignmentLifecycleService service=new AssignmentLifecycleService(access,users,resolver,repository,mongo,notifications);
    Punishment stored;
    AssignmentTemplate template;
    @BeforeEach void setup() {
        template=template();stored=new Punishment();stored.setPunishmentId("case");stored.setStatus("OPEN");stored.setSchool("School");
        stored.setStudentEmail("student@example.test");stored.setTeacherEmail("teacher@example.test");stored.setInfractionName("Horseplay");stored.setInfractionLevel("1");
        stored.setRevision(0L);stored.setInfractionDescription(new ArrayList<>(List.of("Original behavior")));
        stored.setAssignmentTemplateId("original");stored.setAssignmentWork(AssignmentWork.assigned(template));
        when(access.requireCase("case")).thenAnswer(i -> snapshot());
        when(access.requireTemplate("original")).thenReturn(template);
        when(resolver.belongs(any(AssignmentTemplate.class),any(Punishment.class))).thenReturn(true);
        when(resolver.pinned("original",stored)).thenReturn(template);
        when(access.hasCurrentRole("TEACHER")).thenReturn(true);
        when(users.getCurrentStaffEmail()).thenReturn("teacher@example.test");
        when(repository.findById("case")).thenAnswer(i -> Optional.of(snapshot()));
        when(mongo.findAndModify(any(Query.class),any(Update.class),any(FindAndModifyOptions.class),eq(Punishment.class))).thenAnswer(i -> {
            Query query=i.getArgument(0);Update update=i.getArgument(1);
            assertEquals("case",query.getQueryObject().get("_id"));
            if(!Objects.equals(query.getQueryObject().get("revision"),stored.getRevision())) return null;
            var fields=(org.bson.Document)update.getUpdateObject().get("$set");
            if (fields.containsKey("reflectionWork"))
                stored.setReflectionWork(AssignmentWork.copy((AssignmentWork) fields.get("reflectionWork"), AssignmentWork.class));
            else stored.setAssignmentWork(AssignmentWork.copy((AssignmentWork)fields.get("assignmentWork"),AssignmentWork.class));
            stored.setAssignmentTemplateId(fields.getString("assignmentTemplateId"));stored.setStatus(fields.getString("status"));
            stored.setRevision(((Number)fields.get("revision")).longValue());stored.setClosedTimes((Integer)fields.get("closedTimes"));
            return snapshot();
        });
    }
    Punishment snapshot() { var copy=new Punishment();org.springframework.beans.BeanUtils.copyProperties(stored,copy);
        if(stored.getAssignmentWork()!=null) copy.setAssignmentWork(AssignmentWork.copy(stored.getAssignmentWork(),AssignmentWork.class));return copy; }
    static AssignmentTemplate template() {
        var t=new AssignmentTemplate();t.setId("original");t.setInfractionName("Horseplay");t.setLevel(1);t.setCreatedBySystem(true);
        var q=new AssignmentTemplate.TemplateQuestion();q.setId("q1");q.setType(AssignmentTemplate.QuestionType.EXPLORATORY_OPEN);q.setRequired(true);q.setPrompt("What happened?");q.setMinLength(3);
        t.setQuestions(new ArrayList<>(List.of(q)));return t;
    }
    AssignmentLifecycleService.Command command(long version,String answer) {
        var c=new AssignmentLifecycleService.Command();c.setVersion(version);c.setActionId(UUID.randomUUID().toString());c.setCurrentQuestionId("q1");
        var a=new AssignmentWork.Answer();a.setText(answer);c.setAnswers(new LinkedHashMap<>(Map.of("q1",a)));return c;
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"TEACHER", "ADMIN"})
    void reflectionReviewPreservesDisciplineLedgerAndReviewer(String role) {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "reflectionsEnabled", true);
        template.setLevel(4);
        template.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.STAFF_REVIEW);
        stored.setAssignmentWork(null);
        stored.setReflectionWork(AssignmentWork.reflection(template));
        stored.setReflectionOfficeId("office");
        var office = new com.reps.demogcloud.models.officeReferral.OfficeReferral();
        office.setStatus("OPEN");
        when(mongo.findOne(any(Query.class), eq(com.reps.demogcloud.models.officeReferral.OfficeReferral.class))).thenReturn(office);
        when(access.canReadOffice(office)).thenReturn(true);
        stored.setStatus("CLOSED");
        stored.setClosedTimes(5);
        stored.setInfractionLevel("4");
        when(notifications.isEnabled()).thenReturn(true);
        when(users.isCurrentUserStudent()).thenReturn(true);
        when(users.getCurrentUserEmail()).thenReturn(stored.getStudentEmail());
        service.change("case", "save", command(0, "Private draft"));
        when(users.isCurrentUserStudent()).thenReturn(false);
        when(access.hasCurrentRole("TEACHER")).thenReturn(true);
        assertTrue(service.view("case").work().getAnswers().isEmpty());
        when(users.getCurrentStaffEmail()).thenReturn("colleague@example.test");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> service.view("case"));
        when(users.isCurrentUserStudent()).thenReturn(true);
        assertEquals("SUBMITTED", service.change("case", "submit", command(1, "Final answer")).work().getState());
        assertEquals("CLOSED", stored.getStatus());
        when(users.isCurrentUserStudent()).thenReturn(false);
        String actor = role.equals("TEACHER") ? stored.getTeacherEmail() : "admin@example.test";
        when(users.getCurrentStaffEmail()).thenReturn(actor);
        when(users.getCurrentUserEmail()).thenReturn(actor);
        when(access.hasCurrentRole("ADMIN")).thenReturn(role.equals("ADMIN"));
        assertThrows(ResponseStatusException.class, () -> service.change("case", "resolve", command(2, "skip")));
        var approve = command(2, "");
        approve.setDecision("ACCEPT");
        approve.setFeedback("Reviewed together");
        service.change("case", "review", approve);
        var result = service.change("case", "review", approve);
        assertEquals("COMPLETED", result.work().getState());
        assertEquals(1, result.work().getSubmissions().size());
        var entry = result.work().getSubmissions().get(0);
        assertEquals(actor, entry.getReviewer());
        assertNotNull(entry.getReviewedAt());
        assertEquals("Reviewed together", entry.getFeedback());
        assertEquals("ACCEPTED", entry.getOutcome());
        assertEquals(5, stored.getClosedTimes());
        assertEquals("office", stored.getReflectionOfficeId());
        verify(notifications, never()).captureContent(any());
    }

    @Test void answersAndResumeLocationAreSavedInOneCompareAndSet() {
        service.change("case","save",command(0,"A saved answer"));
        assertEquals("A saved answer",stored.getAssignmentWork().getAnswers().get("q1").getText());
        assertEquals("q1",stored.getAssignmentWork().getCurrentQuestionId());assertEquals(1,stored.getAssignmentWork().getVersion());
        assertEquals(List.of("Original behavior"),stored.getInfractionDescription());verify(repository,never()).save(any());
    }

    @Test void guidedPassingClosesOnceAndLegacyWritesCannotBypassProgress() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guidedEnabled", true);
        var guided = GuidedLearningTest.template();
        stored.setAssignmentWork(AssignmentWork.assigned(guided));
        assertThrows(ResponseStatusException.class, () -> service.change("case", "submit", command(0, "bypass")));
        var first = GuidedLearningTest.command(stored.getAssignmentWork(), "answer", "right", null);
        var stale = GuidedLearningTest.command(stored.getAssignmentWork(), "answer", "bad", null);
        service.change("case", "guided", first);
        assertThrows(ResponseStatusException.class, () -> service.change("case", "guided", stale));
        AssignmentLifecycleService.Command completion = null;
        for (int index = 1; index < 5; index++) {
            completion = GuidedLearningTest.command(stored.getAssignmentWork(), "answer", "right", null);
            service.change("case", "guided", completion);
        }
        assertEquals("CLOSED", service.change("case", "guided", completion).caseStatus());
        assertEquals("COMPLETED", stored.getAssignmentWork().getState());
        assertEquals(1, stored.getClosedTimes());
        assertEquals(5, stored.getAssignmentWork().getGuidedAttempt().getCommitted().size());
        assertEquals(100, service.view("case").guided().score());
    }

    @Test void bankRetryReplaysTheSavedQuestionSetAndStaleRetryCannotReplaceIt() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guidedEnabled", true);
        stored.setAssignmentWork(AssignmentWork.assigned(GuidedLearningTest.bankTemplate(3)));
        for (int index = 0; index < 5; index++) {
            service.change("case", "guided", GuidedLearningTest.command(stored.getAssignmentWork(), "answer", "bad", null));
            service.change("case", "guided", GuidedLearningTest.command(stored.getAssignmentWork(), "answer", "right", null));
        }
        var command = GuidedLearningTest.command(stored.getAssignmentWork(), "retry", null, null);
        var stale = GuidedLearningTest.command(stored.getAssignmentWork(), "retry", null, null);
        var saved = service.change("case", "guided", command);
        assertEquals(2, saved.guided().attempt());
        assertEquals(saved.guided(), service.change("case", "guided", command).guided());
        assertThrows(ResponseStatusException.class, () -> service.change("case", "guided", stale));
        assertEquals(1, stored.getAssignmentWork().getPreviousGuidedAttempts().size());
        assertEquals(0, stored.getClosedTimes());
    }

    @Test void restorativeResolutionClosesOnceAndPreservesAnUnfinishedGuidedAttempt() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guidedEnabled", true);
        when(access.hasCurrentRole("TEACHER")).thenReturn(true);
        stored.setAssignmentWork(AssignmentWork.assigned(GuidedLearningTest.bankTemplate(1)));
        for (int index = 0; index < 4; index++) {
            service.change("case", "guided", GuidedLearningTest.command(stored.getAssignmentWork(), "answer", "right", null));
        }
        var lastAnswer = GuidedLearningTest.command(stored.getAssignmentWork(), "answer", "right", null);
        var resolve = command(stored.getAssignmentWork().getVersion(), null);
        resolve.setFeedback("We discussed a plan for tomorrow.");
        assertThrows(IllegalArgumentException.class, () -> service.change("case", "resolve", resolve));
        resolve.setConfirmResolution(true);
        when(users.getCurrentStaffEmail()).thenReturn("unrelated@example.test");
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> service.change("case", "resolve", resolve));
        when(users.getCurrentStaffEmail()).thenReturn("teacher@example.test");
        var saved = service.change("case", "resolve", resolve);
        assertEquals("CLOSED", saved.caseStatus());
        assertEquals("STAFF_RESOLVED", saved.work().getState());
        assertEquals("teacher@example.test", saved.work().getRestorativeResolution().teacherEmail());
        assertEquals("We discussed a plan for tomorrow.", saved.work().getRestorativeResolution().reason());
        assertNotNull(saved.work().getRestorativeResolution().resolvedAt());
        assertEquals(4, saved.work().getGuidedAttempt().getCommitted().size());
        assertNull(saved.guided());
        assertThrows(ResponseStatusException.class, () -> service.change("case", "guided", lastAnswer));
        assertEquals(saved.work().getRestorativeResolution(), service.change("case", "resolve", resolve).work().getRestorativeResolution());
        assertEquals(1, stored.getClosedTimes());
        assertEquals(List.of("Original behavior"), stored.getInfractionDescription());
    }

    @Test void reflectiveAssignmentsCannotBeResolvedAsAutomatedWork() {
        when(access.hasCurrentRole("TEACHER")).thenReturn(true);
        var resolve = command(0, null);
        resolve.setFeedback("Conversation note");
        resolve.setConfirmResolution(true);
        assertThrows(ResponseStatusException.class, () -> service.change("case", "resolve", resolve));
        assertEquals("OPEN", stored.getStatus());
        assertEquals(0, stored.getClosedTimes());
    }
    @Test void simulatedRestartReadsDurableDraftInsteadOfReResolving() {
        service.change("case","save",command(0,"Retained"));
        var restarted=new AssignmentLifecycleService(access,users,resolver,repository,mongo,notifications);
        assertEquals("Retained",restarted.view("case").work().getAnswers().get("q1").getText());
    }
    @Test void exactRetryDoesNotSaveOrSendAgain() {
        var c=command(0,"Retained");service.change("case","save",c);service.change("case","save",c);
        assertEquals(1,stored.getAssignmentWork().getVersion());verify(mongo,times(1)).findAndModify(any(Query.class),any(Update.class),any(FindAndModifyOptions.class),eq(Punishment.class));
    }
    @Test void actionIdCannotBeReusedForDifferentAnswers() {
        var c=command(0,"Original");service.change("case","save",c);c.getAnswers().get("q1").setText("Changed");
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.change("case","save",c)).getStatusCode().value());
    }
    @Test void staleConcurrentSaveIsAConflictAndDoesNotEraseTheWinner() {
        service.change("case","save",command(0,"Winner"));
        assertThrows(ResponseStatusException.class,()->service.change("case","save",command(0,"Loser")));
        assertEquals("Winner",stored.getAssignmentWork().getAnswers().get("q1").getText());
    }
    @Test void databaseRaceAfterReadIsAConflict() {
        when(mongo.findAndModify(any(Query.class),any(Update.class),any(FindAndModifyOptions.class),eq(Punishment.class))).thenReturn(null);
        assertThrows(ResponseStatusException.class,()->service.change("case","save",command(0,"Draft")));
        assertTrue(stored.getAssignmentWork().getAnswers().isEmpty());
    }
    @Test void failedPersistenceDoesNotClaimSuccessOrMutateSavedWork() {
        when(mongo.findAndModify(any(Query.class),any(Update.class),any(FindAndModifyOptions.class),eq(Punishment.class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic"));
        assertThrows(org.springframework.dao.DataAccessException.class,()->service.change("case","save",command(0,"Draft")));
        assertTrue(stored.getAssignmentWork().getAnswers().isEmpty());
    }
    @Test void emptyAndTooShortRequiredAnswersCannotSubmit() {
        for(var answer:List.of("","  ","ab")) assertThrows(IllegalArgumentException.class,()->service.change("case","submit",command(0,answer)));
        assertEquals("OPEN",stored.getStatus());verifyNoInteractions(mongo);
    }

    private AssignmentLifecycleService.Command readingCommand(String optionId, String retryText) {
        var question = template.getQuestions().get(0);
        question.setType(AssignmentTemplate.QuestionType.READING_MC);
        question.setOptions(List.of(new AssignmentTemplate.AnswerOption("right", "Correct", true),
                new AssignmentTemplate.AnswerOption("wrong", "Incorrect", false)));
        question.setRetry(new AssignmentTemplate.RetryConfig(true, AssignmentTemplate.RetryMode.TEXT, "Pause and choose safely", 100));
        stored.setAssignmentWork(AssignmentWork.assigned(template));
        var command = command(0, null);
        command.getAnswers().get("q1").setOptionIds(List.of(optionId));
        command.getAnswers().get("q1").setRetryText(retryText);
        return command;
    }

    @Test void legacyReadingCompletesFromPinnedPolicyWithOneClosureAndStudentNotification() {
        var command = readingCommand("right", null);
        template.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.STAFF_REVIEW);
        when(notifications.isEnabled()).thenReturn(true);

        var result = service.change("case", "submit", command);
        assertEquals("CLOSED", result.caseStatus());
        assertEquals("COMPLETED", result.work().getState());
        var submission = result.work().getSubmissions().get(0);
        assertEquals("AUTO_COMPLETED", submission.getOutcome());
        assertEquals(List.of("right"), submission.getAnswers().get("q1").getOptionIds());
        assertNull(submission.getReviewer());
        assertEquals("CLOSED", service.change("case", "submit", command).caseStatus());
        assertEquals(1, stored.getClosedTimes());
        verify(notifications).prepare(any(Punishment.class), eq("COMPLETED"), eq(command.getActionId()), isNull());
        verify(access, never()).requireStaff();
        verify(mongo, times(1)).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Punishment.class));
    }

    @Test void automaticReadingRejectsIncompleteWorkAndAcceptsValidCopyText() {
        template.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.AUTOMATIC);
        var command = readingCommand("wrong", "Choose");
        assertThrows(IllegalArgumentException.class, () -> service.change("case", "submit", command));
        assertEquals("OPEN", stored.getStatus());
        assertEquals(0, stored.getClosedTimes());
        verifyNoInteractions(mongo);
        command.getAnswers().get("q1").setRetryText("Pause and choose safely!");
        assertEquals("CLOSED", service.change("case", "submit", command).caseStatus());
    }

    @Test void explicitReviewAlsoAppliesToReadingAndPendingWorkStaysPending() {
        template.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.STAFF_REVIEW);
        var command = readingCommand("right", null);
        assertEquals("PENDING", service.change("case", "submit", command).caseStatus());
        template.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.AUTOMATIC);
        var next = command(1, "Another submission");
        assertThrows(ResponseStatusException.class, () -> service.change("case", "submit", next));
        assertEquals("PENDING", stored.getStatus());
        assertEquals(0, stored.getClosedTimes());
    }

    @Test void mixedQuestionsStillRequireReviewEvenWithAnAutomaticPreference() {
        var command = readingCommand("right", null);
        var reflection = template().getQuestions().get(0);
        reflection.setId("reflection");
        template.getQuestions().add(reflection);
        template.setCompletionPolicy(AssignmentTemplate.CompletionPolicy.AUTOMATIC);
        stored.setAssignmentWork(AssignmentWork.assigned(template));
        var response = new AssignmentWork.Answer();
        response.setText("My reflection");
        command.getAnswers().put("reflection", response);
        assertEquals("PENDING", service.change("case", "submit", command).caseStatus());
    }

    @Test void failedAutomaticClosureLeavesReferralAndWorkOpenForRetry() {
        var command = readingCommand("right", null);
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic"))
                .when(mongo).findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(Punishment.class));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> service.change("case", "submit", command));
        assertEquals("OPEN", stored.getStatus());
        assertEquals(0, stored.getClosedTimes());
        assertEquals("ASSIGNED", stored.getAssignmentWork().getState());
        assertTrue(stored.getAssignmentWork().getSubmissions().isEmpty());
    }
    @Test void requiredMissingQuestionAndUnknownAnswerAreRejected() {
        var c=command(0,"Valid");c.setAnswers(Map.of());assertThrows(IllegalArgumentException.class,()->service.change("case","submit",c));
        c.setAnswers(Map.of("forged",new AssignmentWork.Answer()));assertThrows(IllegalArgumentException.class,()->service.change("case","save",c));
    }
    @Test void submitRejectReviseResubmitAcceptPreservesOriginalAndEverySubmission() {
        service.change("case","submit",command(0,"First response"));
        assertEquals("PENDING",stored.getStatus());
        var reject=command(1,"unused");reject.setDecision("REJECT");reject.setFeedback("Please explain the impact");service.change("case","review",reject);
        assertEquals("REJECTED",stored.getAssignmentWork().getState());assertEquals("OPEN",stored.getStatus());
        service.change("case","submit",command(2,"A revised response"));
        var accept=command(3,"unused");accept.setDecision("ACCEPT");service.change("case","review",accept);service.change("case","review",accept);
        assertEquals("CLOSED",stored.getStatus());assertEquals(1,stored.getClosedTimes());
        var history=stored.getAssignmentWork().getSubmissions();assertEquals(2,history.size());
        assertEquals("First response",history.get(0).getAnswers().get("q1").getText());assertEquals("REJECTED",history.get(0).getOutcome());
        assertEquals("ACCEPTED",history.get(1).getOutcome());assertEquals(List.of("Original behavior"),stored.getInfractionDescription());
        verify(access,times(3)).requireStaff();
    }
    @Test void reviewRequiresSubmissionAndRejectionFeedback() {
        var review=command(0,"unused");review.setDecision("ACCEPT");assertThrows(ResponseStatusException.class,()->service.change("case","review",review));
        service.change("case","submit",command(0,"Response"));review.setVersion(1);review.setDecision("REJECT");assertThrows(IllegalArgumentException.class,()->service.change("case","review",review));
    }
    @Test void templateEditsCannotChangeTheAssignedQuestions() {
        template.getQuestions().get(0).setPrompt("Edited prompt");
        assertEquals("What happened?",service.view("case").work().getTemplate().getQuestions().get(0).getPrompt());
    }
    @Test void missingOrInactiveOriginalCannotTriggerReplacement() {
        when(resolver.pinned("original",stored)).thenThrow(new IllegalArgumentException("Assigned template unavailable"));
        assertFalse(service.view("case").available());assertThrows(IllegalArgumentException.class,()->service.change("case","save",command(0,"Saved")));
        verify(resolver,never()).resolve(any(),any(),any(),anyInt());
    }
    @Test void legacyIndexCannotBeTreatedAsRecoverableAnswers() {
        stored.setAssignmentWork(null);stored.setMapIndex(2);var view=service.view("case");
        assertFalse(view.available());assertTrue(view.recoveryRequired());verifyNoInteractions(mongo);
    }
    @Test void legacyUnboundCaseIsNotAutomaticallyAssigned() {
        stored.setAssignmentWork(null);stored.setAssignmentTemplateId(null);assertFalse(service.view("case").available());verifyNoInteractions(mongo);
    }

    @Test void activeReleaseRecoveryRequiresExactCurrentChoiceAndStartsClean() {
        stored.setAssignmentWork(null);
        stored.setAssignmentTemplateId(null);
        stored.setMapIndex(3);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"guidedEnabled",true);
        var id = "reps:curriculum:fixture-1:horseplay-1";
        template.setId(id);
        when(resolver.activeRecovery(any())).thenReturn(template);
        when(resolver.pinned(eq(id),any(Punishment.class))).thenReturn(template);
        assertEquals(id,service.view("case").recovery().releaseId());
        var c=command(0,"unused");
        c.setConfirmRestart(true);
        c.setFeedback("Verified category and reviewed remaining work");
        c.setTemplateId("reps:curriculum:old:horseplay-1");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.change("case","bind",c));
        c.setTemplateId(id);
        service.change("case","bind",c);
        assertEquals(id,stored.getAssignmentTemplateId());
        assertTrue(stored.getAssignmentWork().getAnswers().isEmpty());
        assertNull(stored.getAssignmentWork().getFeedback());
        service.change("case","bind",c);
        var changes = org.mockito.ArgumentCaptor.forClass(Update.class);
        verify(mongo,times(1)).findAndModify(any(Query.class),changes.capture(),any(FindAndModifyOptions.class),eq(Punishment.class));
        var audit = (Punishment.Recovery) changes.getValue().getUpdateObject().get("$push",org.bson.Document.class).get("assignmentRecoveries");
        assertEquals("fixture-1",audit.selectedVersion());
        assertEquals(3,audit.previousIndex());
        assertEquals("teacher@example.test",audit.actor());
        assertEquals(c.getFeedback(),audit.reason());
        assertNotNull(audit.at());
    }

    @Test void noReplacementForHealthyOrOtherTeachersWork() {
        var c=command(0,"unused"); c.setConfirmRestart(true); c.setTemplateId("original"); c.setFeedback("Review");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.change("case","bind",c));
        stored.setAssignmentWork(null); stored.setAssignmentTemplateId(null);
        when(users.getCurrentStaffEmail()).thenReturn("another@example.test");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->service.change("case","bind",c));
        verifyNoInteractions(mongo);
    }

    @Test void existingCfrSnapshotCannotBeOpenedOrRebound() {
        stored.setStatus("CFR");

        var view = service.view("case");
        assertEquals("CFR", view.caseStatus());
        assertFalse(view.available());
        assertNull(view.work().getTemplate());
        var bind = command(0, "Unused");
        bind.setConfirmRestart(true);
        bind.setTemplateId("original");
        assertEquals(409, assertThrows(ResponseStatusException.class,
                () -> service.change("case", "bind", bind)).getStatusCode().value());
        verifyNoInteractions(mongo, resolver);
        assertEquals("original", stored.getAssignmentTemplateId());
    }
    @Test void explicitLegacyRecoveryPreservesDescriptionsAndHistory() {
        stored.setAssignmentWork(null);stored.setMapIndex(2);stored.setAnswerHistory(new Date(),List.of("Historical answer"));
        var before=stored.getAnswerHistory();var c=command(0,"unused");c.setTemplateId("original");c.setConfirmRestart(true);c.setFeedback("Identity and intended assignment confirmed");
        service.change("case","bind",c);assertNotNull(stored.getAssignmentWork());assertEquals(before,stored.getAnswerHistory());assertEquals(List.of("Original behavior"),stored.getInfractionDescription());
    }
    @Test void recoveryRequiresExplicitConfirmation() {
        stored.setAssignmentWork(AssignmentWork.unavailable("Missing"));var c=command(0,"unused");c.setTemplateId("original");
        assertThrows(IllegalArgumentException.class,()->service.change("case","bind",c));verifyNoInteractions(mongo);
    }
    @Test void defaultsOnlyRejectsCustomAttachmentBeforeWriting() {
        stored.setAssignmentWork(AssignmentWork.unavailable("Missing"));
        template.setCreatedBySystem(false);
        var bind = command(0, "unused");
        bind.setTemplateId("original");
        bind.setConfirmRestart(true);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> service.change("case", "bind", bind));
        verifyNoInteractions(mongo);
    }
    @Test void legacyMissingOriginalCanBeExplicitlyRecoveredWithoutChangingTheCatalog() {
        stored.setAssignmentWork(null);stored.setAssignmentTemplateId("removed");
        when(resolver.pinned("removed",stored)).thenThrow(new IllegalArgumentException("Original removed"));
        var c=command(0,"unused");c.setTemplateId("original");c.setConfirmRestart(true);c.setFeedback("Confirmed missing original");
        service.change("case","bind",c);
        assertEquals("original",stored.getAssignmentTemplateId());
        assertEquals("ASSIGNED",stored.getAssignmentWork().getState());
        assertEquals(List.of("Original behavior"),stored.getInfractionDescription());
    }
    @Test void submittedWorkRemainsReviewableFromItsSnapshotAfterCatalogRetirement() {
        service.change("case","submit",command(0,"An original response"));
        when(resolver.pinned("original",stored)).thenThrow(new IllegalArgumentException("Catalog entry retired"));
        assertTrue(service.view("case").available());
        var review=command(1,"unused");review.setDecision("ACCEPT");service.change("case","review",review);
        assertEquals("CLOSED",stored.getStatus());assertEquals("What happened?",stored.getAssignmentWork().getSubmissions().get(0).getTemplate().getQuestions().get(0).getPrompt());
    }
    @Test void caseAndNotificationIntentShareOneAtomicUpdate() {
        when(notifications.isEnabled()).thenReturn(true);
        doAnswer(i -> { Punishment p=i.getArgument(0);var intent=new com.reps.demogcloud.models.email.RequiredNotification();intent.setEvent("SUBMITTED");p.setRequiredNotifications(new ArrayList<>(List.of(intent)));return true; })
                .when(notifications).prepare(any(),eq("SUBMITTED"),anyString(),isNull());
        service.change("case","submit",command(0,"Full response"));
        var captured=org.mockito.ArgumentCaptor.forClass(Update.class);verify(mongo).findAndModify(any(Query.class),captured.capture(),any(FindAndModifyOptions.class),eq(Punishment.class));
        assertTrue(((org.bson.Document)captured.getValue().getUpdateObject().get("$set")).containsKey("requiredNotifications"));
        verify(notifications).captureContent(any(Punishment.class));
    }
    @Test void readingRequiresRealOptionIdsOrAnAcceptableRetry() {
        var q=template.getQuestions().get(0);q.setType(AssignmentTemplate.QuestionType.READING_MC);
        q.setOptions(List.of(new AssignmentTemplate.AnswerOption("yes","Correct",true),new AssignmentTemplate.AnswerOption("no","Wrong",false)));
        var a=new AssignmentWork.Answer();a.setOptionIds(List.of("no"));
        assertThrows(IllegalArgumentException.class,()->AssignmentLifecycleService.validate(template,Map.of("q1",a),true));
        a.setOptionIds(List.of("yes"));assertDoesNotThrow(()->AssignmentLifecycleService.validate(template,Map.of("q1",a),true));
        a.setOptionIds(List.of("true"));assertThrows(IllegalArgumentException.class,()->AssignmentLifecycleService.validate(template,Map.of("q1",a),true));
        var retry=new AssignmentTemplate.RetryConfig();retry.setEnabled(true);retry.setTextToCopy("A respectful response");q.setRetry(retry);a.setOptionIds(List.of("no"));a.setRetryText("A respectful response");
        assertDoesNotThrow(()->AssignmentLifecycleService.validate(template,Map.of("q1",a),true));
    }
    @Test void singleChoiceKeepsLegacyAnyCorrectOptionBehaviorAndMultipleChoiceHonorsGradingMode() {
        var q=template.getQuestions().get(0);q.setType(AssignmentTemplate.QuestionType.READING_MC);
        q.setOptions(List.of(new AssignmentTemplate.AnswerOption("a","First correct",true),new AssignmentTemplate.AnswerOption("b","Second correct",true)));
        q.setSelectionMode(AssignmentTemplate.SelectionMode.SINGLE);q.setGradingMode(AssignmentTemplate.GradingMode.ALL_CORRECT);
        var answer=new AssignmentWork.Answer();answer.setOptionIds(List.of("a"));
        assertDoesNotThrow(()->AssignmentLifecycleService.validate(template,Map.of("q1",answer),true));
        q.setSelectionMode(AssignmentTemplate.SelectionMode.MULTIPLE);
        assertThrows(IllegalArgumentException.class,()->AssignmentLifecycleService.validate(template,Map.of("q1",answer),true));
        answer.setOptionIds(List.of("a","b"));assertDoesNotThrow(()->AssignmentLifecycleService.validate(template,Map.of("q1",answer),true));
        answer.setOptionIds(List.of("b"));q.setGradingMode(AssignmentTemplate.GradingMode.ANY_CORRECT);
        assertDoesNotThrow(()->AssignmentLifecycleService.validate(template,Map.of("q1",answer),true));
    }
}
