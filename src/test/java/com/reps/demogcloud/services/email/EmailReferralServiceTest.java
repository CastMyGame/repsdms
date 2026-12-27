package com.reps.demogcloud.services.email;

import com.reps.demogcloud.data.InfractionRepository;
import com.reps.demogcloud.data.SchoolRepository;
import com.reps.demogcloud.data.StudentRepository;
import com.reps.demogcloud.models.infraction.Infraction;
import com.reps.demogcloud.models.punishment.Punishment;
import com.reps.demogcloud.models.punishment.PunishmentFormRequest;
import com.reps.demogcloud.models.punishment.PunishmentResponse;
import com.reps.demogcloud.models.school.School;
import com.reps.demogcloud.models.student.Student;
import com.reps.demogcloud.services.EmailService;
import jakarta.mail.MessagingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.security.access.AccessDeniedException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailReferralServiceTest {

    @Mock
    private EmailTemplateBuilderService emailTemplateBuilderService;

    @Mock
    private StudentRepository studentRepository;

    @Mock
    private InfractionRepository infractionRepository;

    @Mock
    private SchoolRepository schoolRepository;

    @Mock
    private EmailService emailService;

    @Mock private EmailNotificationService notificationService;

    @InjectMocks
    private EmailReferralService emailReferralService;

    @ParameterizedTest
    @CsvSource({"Behavioral Concern, BC", "Academic Concern, AC", "Dress Code, OPEN", "Dress Code, CFR"})
    void deliveryFailureReturnsSavedReferralWithItsOriginalStatus(String type, String status)
            throws MessagingException {
        String studentEmail = "student@example.test";
        String teacherEmail = "teacher@example.test";
        Student student = new Student();
        student.setSchool("Synthetic School");
        student.setStudentEmail(studentEmail);
        Infraction infraction = new Infraction();
        infraction.setInfractionName(type);
        infraction.setInfractionLevel("1");
        Punishment saved = new Punishment();
        saved.setPunishmentId("saved-case");
        saved.setStudentEmail(studentEmail);
        saved.setTeacherEmail(teacherEmail);
        saved.setInfractionId("synthetic-infraction");
        saved.setInfractionName(type);
        saved.setInfractionLevel("1");
        saved.setInfractionDescription(List.of("Synthetic referral"));
        saved.setClosedTimes(1);
        saved.setStatus(status);
        when(studentRepository.findByStudentEmailIgnoreCase(studentEmail)).thenReturn(student);
        when(infractionRepository.findByInfractionId("synthetic-infraction")).thenReturn(infraction);
        when(schoolRepository.findBySchoolNameIgnoreCase("Synthetic School"))
                .thenReturn(Optional.of(new School()));

        PunishmentResponse result;
        if ("CFR".equals(status)) {
            doThrow(new MessagingException("Provider unavailable")).when(notificationService)
                    .sendPtsEmail(any(), eq(teacherEmail), eq(studentEmail), any(), any(), eq("en"));
            result = emailReferralService.sendCFREmailBasedOnType(saved);
            verifyNoInteractions(emailService);
        } else {
            doThrow(new MailSendException("SMTP unavailable")).when(emailService)
                    .sendPtsEmail(any(), eq(teacherEmail), eq(studentEmail), any(), any(), eq("en"));
            result = emailReferralService.sendEmailBasedOnType(new PunishmentFormRequest(), saved, emailService);
            verifyNoInteractions(notificationService);
        }

        assertEquals(PunishmentResponse.NotificationStatus.DELIVERY_UNCONFIRMED, result.getNotificationStatus());
        assertNull(result.getError());
        assertSame(saved, result.getPunishment());
        assertEquals("saved-case", saved.getPunishmentId());
        assertEquals(status, saved.getStatus());
        assertEquals(type, saved.getInfractionName());
        assertEquals("1", saved.getInfractionLevel());
        assertEquals(studentEmail, saved.getStudentEmail());
        assertEquals(teacherEmail, saved.getTeacherEmail());
    }

    @Test
    void notificationAuthorizationFailureIsNotReportedAsDeliveryFailure() throws MessagingException {
        Punishment saved = new Punishment();
        Student student = new Student();
        Infraction infraction = new Infraction();
        infraction.setInfractionName("Dress Code");
        PunishmentResponse response = PunishmentResponse.builder().punishment(saved).build();
        doThrow(new AccessDeniedException("Denied sender")).when(emailService)
                .sendPtsEmail(any(), any(), any(), any(), any(), any());

        assertThrows(AccessDeniedException.class,
                () -> emailReferralService.sendInfractionNotification(saved, emailService, student, infraction, response));
        assertNull(response.getNotificationStatus());
    }

    @Test
    void sendEmailBasedOnType_shouldSendReferralEmail_forLevelFourAfterCounterIncrement() throws MessagingException {
        PunishmentFormRequest formRequest = new PunishmentFormRequest();

        Student student = new Student();
        student.setStudentEmail("student@test.com");
        student.setParentEmail("parent@test.com");
        student.setFirstName("John");
        student.setLastName("Doe");
        student.setSchool("Burke High");
        student.setPreferredLanguage("en");

        Infraction infraction = new Infraction();
        infraction.setInfractionId("INF-1");
        infraction.setInfractionName("Tardy");
        infraction.setInfractionLevel("4");

        Punishment punishment = new Punishment();
        punishment.setPunishmentId("P-1");
        punishment.setStudentEmail("student@test.com");
        punishment.setTeacherEmail("teacher@test.com");
        punishment.setInfractionId("INF-1");
        punishment.setClosedTimes(5);
        punishment.setInfractionLevel("4");
        punishment.setStatus("CLOSED");

        School school = new School();
        school.setSchoolName("Burke High");
        school.setMaxPunishLevel(3);

        punishment.setInfractionDescription(List.of("Late today"));
        when(studentRepository.findByStudentEmailIgnoreCase("student@test.com")).thenReturn(student);
        when(infractionRepository.findByInfractionId("INF-1")).thenReturn(infraction);
        when(schoolRepository.findBySchoolNameIgnoreCase("Burke High")).thenReturn(Optional.of(school));
        when(emailTemplateBuilderService.translateUserInput("Late today", "en")).thenReturn("Late today");
        when(emailTemplateBuilderService.buildSubject("Burke High", "John", "Doe", "en", true))
                .thenReturn("Office Referral Subject");
        when(emailTemplateBuilderService.buildOfficeReferralMessage(
                eq("John"), eq("Doe"), eq("Tardy"), eq("Late today"), eq("en")))
                .thenReturn("Office Referral Message");

        PunishmentResponse result = emailReferralService.sendEmailBasedOnType(formRequest, punishment, emailService);

        assertNotNull(result);
        assertNull(result.getNotificationStatus());
        assertEquals("CLOSED", punishment.getStatus());
        assertNull(punishment.getTimeClosed());
        assertEquals("Office Referral Subject", result.getSubject());
        assertEquals("Office Referral Message", result.getMessage());
        assertEquals("parent@test.com", result.getParentToEmail());
        assertEquals("student@test.com", result.getStudentToEmail());
        assertEquals("teacher@test.com", result.getTeacherToEmail());

        verify(emailService, times(1))
                .sendEmail("teacher@test.com", "Office Referral Subject", "Office Referral Message", "en");
        verify(emailService, never()).sendPtsEmail(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void sendEmailBasedOnType_shouldSendInfractionNotification_forOrdinaryEvent() throws MessagingException {
        PunishmentFormRequest formRequest = new PunishmentFormRequest();

        Student student = new Student();
        student.setStudentEmail("student@test.com");
        student.setParentEmail("parent@test.com");
        student.setFirstName("John");
        student.setLastName("Doe");
        student.setSchool("Burke High");
        student.setPreferredLanguage("en");

        Infraction infraction = new Infraction();
        infraction.setInfractionId("INF-1");
        infraction.setInfractionName("Tardy");
        infraction.setInfractionLevel("2");

        Punishment punishment = new Punishment();
        punishment.setPunishmentId("P-1");
        punishment.setStudentEmail("student@test.com");
        punishment.setTeacherEmail("teacher@test.com");
        punishment.setInfractionId("INF-1");
        punishment.setClosedTimes(1);
        punishment.setInfractionDescription(new ArrayList<>(List.of("Talking during lesson")));

        School school = new School();
        school.setSchoolName("Burke High");
        school.setMaxPunishLevel(3);

        when(studentRepository.findByStudentEmailIgnoreCase("student@test.com")).thenReturn(student);
        when(infractionRepository.findByInfractionId("INF-1")).thenReturn(infraction);
        when(schoolRepository.findBySchoolNameIgnoreCase("Burke High")).thenReturn(Optional.of(school));
        when(emailTemplateBuilderService.createEmailText(
                "John", "Doe", "2", "Tardy", "Talking during lesson", "student@test.com", "en"))
                .thenReturn("Infraction Message");
        when(emailTemplateBuilderService.buildSubject("Burke High", "John", "Doe", "en", false))
                .thenReturn("Infraction Subject");

        PunishmentResponse result = emailReferralService.sendEmailBasedOnType(formRequest, punishment, emailService);

        assertNotNull(result);
        assertEquals("Infraction Message", result.getMessage());
        assertEquals("Infraction Subject", result.getSubject());
        assertEquals("parent@test.com", result.getParentToEmail());
        assertEquals("student@test.com", result.getStudentToEmail());
        assertEquals("teacher@test.com", result.getTeacherToEmail());

        verify(emailService, times(1)).sendPtsEmail(
                "parent@test.com",
                "teacher@test.com",
                "student@test.com",
                "Infraction Message",
                "Infraction Subject",
                "en"
        );
        verify(emailService, never()).sendEmail(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void sendEmailBasedOnType_shouldThrow_whenSchoolNotFound() throws MessagingException {
        PunishmentFormRequest formRequest = new PunishmentFormRequest();

        Student student = new Student();
        student.setStudentEmail("student@test.com");
        student.setSchool("Missing School");

        Infraction infraction = new Infraction();
        infraction.setInfractionId("INF-1");

        Punishment punishment = new Punishment();
        punishment.setStudentEmail("student@test.com");
        punishment.setTeacherEmail("teacher@test.com");
        punishment.setInfractionId("INF-1");

        when(studentRepository.findByStudentEmailIgnoreCase("student@test.com")).thenReturn(student);
        when(infractionRepository.findByInfractionId("INF-1")).thenReturn(infraction);
        when(schoolRepository.findBySchoolNameIgnoreCase("Missing School")).thenReturn(Optional.empty());

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> emailReferralService.sendEmailBasedOnType(formRequest, punishment, emailService)
        );

        assertEquals("School not found: Missing School", exception.getMessage());
        verify(emailService, never()).sendEmail(anyString(), anyString(), anyString(), anyString());
        verify(emailService, never()).sendPtsEmail(anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void sendInfractionNotification_missingDescriptionCannotSendMisleadingContent() throws MessagingException {
        Student student = new Student();
        student.setStudentEmail("student@test.com");
        student.setParentEmail("parent@test.com");
        student.setFirstName("John");
        student.setLastName("Doe");
        student.setSchool("Burke High");
        student.setPreferredLanguage("en");

        Infraction infraction = new Infraction();
        infraction.setInfractionName("Tardy");
        infraction.setInfractionLevel("1");

        Punishment punishment = new Punishment();
        punishment.setStudentEmail("student@test.com");
        punishment.setTeacherEmail("teacher@test.com");
        punishment.setInfractionDescription(null);

        PunishmentResponse response = new PunishmentResponse();
        response.setParentToEmail("parent@test.com");
        response.setStudentToEmail("student@test.com");
        response.setTeacherToEmail("teacher@test.com");

        when(emailTemplateBuilderService.createEmailText("John","Doe","1","Tardy","","student@test.com","en"))
                .thenThrow(new IllegalArgumentException("Required email content is missing"));
        assertThrows(IllegalArgumentException.class,()->emailReferralService.sendInfractionNotification(punishment,emailService,student,infraction,response));
        verifyNoInteractions(emailService);
    }

    @Test
    void sendCFREmailBasedOnType_shouldBuildResponseAndSetTimeClosed() throws Exception {
        Student student = new Student();
        student.setStudentEmail("student@test.com");
        student.setParentEmail("parent@test.com");
        student.setFirstName("John");
        student.setLastName("Doe");
        student.setSchool("Burke High");
        student.setPreferredLanguage("en");

        Infraction infraction = new Infraction();
        infraction.setInfractionId("INF-1");
        infraction.setInfractionName("Tardy");

        Punishment punishment = new Punishment();
        punishment.setPunishmentId("P-1");
        punishment.setStudentEmail("student@test.com");
        punishment.setTeacherEmail("teacher@test.com");
        punishment.setInfractionId("INF-1");
        punishment.setInfractionDescription(List.of("Actual behavior"));

        School school = new School();
        school.setSchoolName("Burke High");

        when(studentRepository.findByStudentEmailIgnoreCase("student@test.com")).thenReturn(student);
        when(infractionRepository.findByInfractionId("INF-1")).thenReturn(infraction);
        when(schoolRepository.findBySchoolNameIgnoreCase("Burke High")).thenReturn(Optional.of(school));
        when(emailTemplateBuilderService.buildSubject("Burke High", "John", "Doe", "en", false))
                .thenReturn("CFR Subject");
        when(emailTemplateBuilderService.createCFRMessage(
                "John", "Doe", "Tardy", "Actual behavior", "teacher@test.com", "student@test.com", "en"))
                .thenReturn("CFR Message");

        PunishmentResponse result = emailReferralService.sendCFREmailBasedOnType(punishment);

        verify(notificationService).sendPtsEmail("parent@test.com","teacher@test.com","student@test.com","CFR Message","CFR Subject","en");
        assertNotNull(result);
        assertEquals("CFR Subject", result.getSubject());
        assertEquals("CFR Message", result.getMessage());
        assertEquals("parent@test.com", result.getParentToEmail());
        assertEquals("student@test.com", result.getStudentToEmail());
        assertEquals("teacher@test.com", result.getTeacherToEmail());
        assertNotNull(punishment.getTimeClosed());
    }

    @Test
    void sendCFREmailBasedOnType_shouldThrow_whenSchoolNotFound() throws Exception {
        Student student = new Student();
        student.setStudentEmail("student@test.com");
        student.setSchool("Missing School");

        Infraction infraction = new Infraction();
        infraction.setInfractionId("INF-1");

        Punishment punishment = new Punishment();
        punishment.setStudentEmail("student@test.com");
        punishment.setTeacherEmail("teacher@test.com");
        punishment.setInfractionId("INF-1");

        when(studentRepository.findByStudentEmailIgnoreCase("student@test.com")).thenReturn(student);
        when(infractionRepository.findByInfractionId("INF-1")).thenReturn(infraction);
        when(schoolRepository.findBySchoolNameIgnoreCase("Missing School")).thenReturn(Optional.empty());

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> emailReferralService.sendCFREmailBasedOnType(punishment)
        );

        assertEquals("School not found: Missing School", exception.getMessage());
    }
}
