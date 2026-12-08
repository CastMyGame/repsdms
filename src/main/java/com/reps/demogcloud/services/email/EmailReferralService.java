package com.reps.demogcloud.services.email;

import com.reps.demogcloud.data.InfractionRepository;
import com.reps.demogcloud.data.PunishRepository;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class EmailReferralService {

    private final EmailTemplateBuilderService emailTemplateBuilderService;
    private final EmailNotificationService notificationService;
    private final PunishRepository punishRepository;
    private final StudentRepository studentRepository;
    private final InfractionRepository infractionRepository;
    private final SchoolRepository schoolRepository;

    public PunishmentResponse sendEmailBasedOnType(
            PunishmentFormRequest formRequest,
            Punishment punishment,
            EmailService emailService
    ) throws MessagingException {
        Student student = studentRepository.findByStudentEmailIgnoreCase(punishment.getStudentEmail());
        Infraction infraction = infractionRepository.findByInfractionId(punishment.getInfractionId());
        Optional<School> ourSchoolOpt = schoolRepository.findBySchoolNameIgnoreCase(student.getSchool());

        School ourSchool = ourSchoolOpt.orElseThrow(() ->
                new IllegalStateException("School not found: " + student.getSchool())
        );

        PunishmentResponse response = setUpPunishmentResponse(punishment, student);
        response.setSubject(ourSchool.getSchoolName() + " Referral for " + student.getFirstName() + " " + student.getLastName());

        if (punishment.getClosedTimes() == ourSchool.getMaxPunishLevel()) {
            punishment.setTimeClosed(LocalDate.now());
            punishment.setStatus("REFERRAL");
            punishRepository.save(punishment);

            List<Punishment> history = new ArrayList<>();
            history.addAll(punishRepository.findByStudentEmailIgnoreCaseAndInfractionIdAndStatusAndArchived(
                    student.getStudentEmail(), infraction.getInfractionName(), "CLOSED", false));
            history.addAll(punishRepository.findByStudentEmailIgnoreCaseAndInfractionIdAndStatusAndArchived(
                    student.getStudentEmail(), infraction.getInfractionName(), "REFERRAL", false));
            history.addAll(punishRepository.findByStudentEmailIgnoreCaseAndInfractionIdAndStatusAndArchived(
                    student.getStudentEmail(), infraction.getInfractionName(), "CFR", false));

            List<String> summaryLines = new ArrayList<>();
            for (Punishment past : history) {
                String timeCreated = String.valueOf(past.getTimeCreated());
                String timeClosed = String.valueOf(past.getTimeClosed());

                String rawDescription = String.valueOf(past.getInfractionDescription());
                String translatedDescription = emailTemplateBuilderService.translateUserInput(
                        rawDescription,
                        student.getPreferredLanguage()
                );

                String line = "Infraction took place on " + timeCreated
                        + ", Description: " + translatedDescription
                        + ". Assignment completed on " + timeClosed;

                summaryLines.add(emailTemplateBuilderService.replaceString(line));
            }

            String summary = String.join("\n", summaryLines);

            response.setSubject(emailTemplateBuilderService.buildSubject(
                    ourSchool.getSchoolName(),
                    student.getFirstName(),
                    student.getLastName(),
                    student.getPreferredLanguage(),
                    true
            ));
            response.setMessage(emailTemplateBuilderService.buildOfficeReferralMessage(
                    student.getFirstName(),
                    student.getLastName(),
                    infraction.getInfractionName(),
                    summary,
                    student.getPreferredLanguage()
            ));

            emailService.sendEmail(
                    response.getTeacherToEmail(),
                    response.getSubject(),
                    response.getMessage(),
                    student.getPreferredLanguage()
            );
        } else {
            sendInfractionNotification(punishment, emailService, student, infraction, response);
        }

        return response;
    }

    public void sendInfractionNotification(
            Punishment punishment,
            EmailService emailService,
            Student student,
            Infraction infraction,
            PunishmentResponse response
    ) throws MessagingException {
        String description0 = "";
        if (punishment.getInfractionDescription() != null && !punishment.getInfractionDescription().isEmpty()) {
            description0 = punishment.getInfractionDescription().get(0);
        }

        String msg, subject;
        if(com.reps.demogcloud.models.enums.InfractionType.isSpecialCase(infraction.getInfractionName())) {
            var content=java.util.Map.of("infractionName",infraction.getInfractionName(),"description",description(punishment),"status",java.util.Objects.toString(punishment.getStatus(),""));
            msg=emailTemplateBuilderService.buildCaseMessage("punishment","CREATED",content,student.getFirstName(),student.getLastName(),punishment.getTeacherEmail(),student.getPreferredLanguage());
            subject=emailTemplateBuilderService.buildCommunicationSubject("punishment",content,student.getSchool(),student.getFirstName(),student.getLastName(),student.getPreferredLanguage());
        } else {
            msg=emailTemplateBuilderService.createEmailText(student.getFirstName(),student.getLastName(),infraction.getInfractionLevel(),
                    infraction.getInfractionName(),description0,student.getStudentEmail(),student.getPreferredLanguage());
            subject=emailTemplateBuilderService.buildSubject(student.getSchool(),student.getFirstName(),student.getLastName(),student.getPreferredLanguage(),false);
        }
        response.setMessage(msg);
        response.setSubject(subject);

        attemptNotification(response, () -> emailService.sendPtsEmail(
                response.getParentToEmail(),
                response.getTeacherToEmail(),
                response.getStudentToEmail(),
                msg,
                subject,
                student.getPreferredLanguage()
        ));
    }

    public PunishmentResponse sendCFREmailBasedOnType(Punishment punishment) throws MessagingException {
        Student student = studentRepository.findByStudentEmailIgnoreCase(punishment.getStudentEmail());
        Infraction infraction = infractionRepository.findByInfractionId(punishment.getInfractionId());
        Optional<School> schoolOpt = schoolRepository.findBySchoolNameIgnoreCase(student.getSchool());

        School school = schoolOpt.orElseThrow(() ->
                new IllegalStateException("School not found: " + student.getSchool())
        );

        PunishmentResponse response = setUpPunishmentResponse(punishment, student);
        response.setSubject(emailTemplateBuilderService.buildSubject(
                school.getSchoolName(),
                student.getFirstName(),
                student.getLastName(),
                student.getPreferredLanguage(),
                false
        ));

        punishment.setTimeClosed(LocalDate.now());

        String message = emailTemplateBuilderService.createCFRMessage(
                student.getFirstName(),
                student.getLastName(),
                infraction.getInfractionName(),
                description(punishment),
                response.getTeacherToEmail(),
                student.getStudentEmail(),
                student.getPreferredLanguage()
        );

        response.setMessage(message);
        attemptNotification(response, () -> notificationService.sendPtsEmail(
                response.getParentToEmail(), response.getTeacherToEmail(), response.getStudentToEmail(),
                message, response.getSubject(), student.getPreferredLanguage()));
        return response;
    }

    private void attemptNotification(PunishmentResponse response, NotificationSend send) {
        try {
            send.run();
        } catch (MailException | MessagingException failure) {
            response.setNotificationStatus(PunishmentResponse.NotificationStatus.DELIVERY_UNCONFIRMED);
            log.warn("Referral notification delivery could not be confirmed for case {} ({})",
                    response.getPunishment().getPunishmentId(), failure.getClass().getSimpleName());
        }
    }

    @FunctionalInterface
    private interface NotificationSend {
        void run() throws MessagingException;
    }

    private String description(Punishment p) {
        return p.getInfractionDescription()==null || p.getInfractionDescription().isEmpty()?null:p.getInfractionDescription().get(0);
    }

    private PunishmentResponse setUpPunishmentResponse(Punishment punishment, Student student) {
        PunishmentResponse response = new PunishmentResponse();
        response.setParentToEmail(student.getParentEmail());
        response.setStudentToEmail(student.getStudentEmail());
        response.setTeacherToEmail(punishment.getTeacherEmail());
        response.setPunishment(punishment);
        return response;
    }
}
