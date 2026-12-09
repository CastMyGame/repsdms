package com.reps.demogcloud.models.punishment;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.*;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Getter
@Setter
@Builder
public class PunishmentResponse {
    private Punishment punishment;
    private String error;
    private String parentToEmail;
    private String studentToEmail;
    private String teacherToEmail;
    private String subject;
    private String message;
    private String currencyOperationId;
    private String currencyState;
    private Integer teacherCurrency;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private NotificationStatus notificationStatus;

    public enum NotificationStatus {
        DELIVERY_UNCONFIRMED
    }

}
