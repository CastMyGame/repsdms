package com.reps.demogcloud.controllers;

import com.reps.demogcloud.exceptions.ResourceNotFoundException;
import com.reps.demogcloud.models.officeReferral.OfficeReferral;
import com.reps.demogcloud.models.officeReferral.OfficeReferralCloseRequest;
import com.reps.demogcloud.models.officeReferral.OfficeReferralRequest;
import com.reps.demogcloud.models.officeReferral.OfficeReferralResponse;
import com.reps.demogcloud.services.OfficeReferralService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import jakarta.mail.MessagingException;
import java.util.List;

@RestController
@RequiredArgsConstructor
@CrossOrigin(
        origins = {
                "http://localhost:3000/",
                "https://repsdiscipline.vercel.app",
                "https://repsdev.vercel.app"
        }
)
@RequestMapping("/officeReferral/v1")
public class OfficeReferralController {

    private final OfficeReferralService officeReferralService;
    private final com.reps.demogcloud.services.WorkflowAccessService access;
    private final com.reps.demogcloud.services.UserContextService users;

    @GetMapping("/punishments")
    public ResponseEntity<List<OfficeReferral>> getAll() {
        access.requireStaff();
        var message = officeReferralService.findAll();
        return ResponseEntity
                .accepted()
                .body(message.stream().filter(access::canReadOffice).toList());
    }
    @GetMapping("/{id}/review")
    public OfficeReferralService.OfficeReview review(@PathVariable String id) {
        return officeReferralService.review(id);
    }

    @GetMapping("/id/{id}")
    public ResponseEntity<OfficeReferral> getByReferralId(@PathVariable String id) throws ResourceNotFoundException {
        var message = officeReferralService.findByReferralId(id);
        if(!access.canReadOffice(message)) throw new org.springframework.security.access.AccessDeniedException("Access denied");

        return ResponseEntity
                .accepted()
                .body(message);
    }

    @GetMapping("/admin/{email}")
    public ResponseEntity<List<OfficeReferral>> getByAdminEmail(@PathVariable String email) throws ResourceNotFoundException {
        access.requireStaff();
        var message = officeReferralService.findByAdminEmail(email);

        return ResponseEntity
                .accepted()
                .body(message.stream().filter(access::canReadOffice).toList());
    }
    @PostMapping("/startPunish/adminReferral")
    public ResponseEntity<List<OfficeReferral>> createNewAdminReferralBulk(@RequestBody List<OfficeReferralRequest> officeReferralListRequest) {
        access.requireStaff();
        for(var request:officeReferralListRequest) { request.setTeacherEmail(users.getCurrentStaffEmail()); }
        var message = officeReferralService.createNewAdminReferralBulk(officeReferralListRequest);

        return ResponseEntity
                .accepted()
                .body(message);
    }

    @PostMapping("/closeId")
    public ResponseEntity<OfficeReferralResponse> closeByReferralId(@RequestBody OfficeReferralCloseRequest request) throws ResourceNotFoundException, MessagingException {
        var message = officeReferralService.closeByReferralId(request);

        return ResponseEntity
                .accepted()
                .body(message);
    }

    @PostMapping("/submit/{id}")
    public ResponseEntity<OfficeReferralResponse> submitByReferralId(@PathVariable String id) throws ResourceNotFoundException, MessagingException {
        var message = officeReferralService.submitByReferralId(id);

        return ResponseEntity
                .accepted()
                .body(message);
    }

    @PutMapping("/{id}/index/{index}")
    public ResponseEntity<OfficeReferral> updateMapIndex(@PathVariable String id, @PathVariable int index) throws ResourceNotFoundException {
        var message = officeReferralService.updateMapIndex(id,index);

        return ResponseEntity
                .accepted()
                .body(message);
    }

    @PutMapping("/rejected/{punishmentId}")
    public ResponseEntity<OfficeReferral> rejectAnswers(@PathVariable String punishmentId) throws MessagingException {
        OfficeReferral response = officeReferralService.rejectAnswers(punishmentId);
        return ResponseEntity
                .accepted()
                .body(response);
    }

    @PutMapping("/descriptions")
    public ResponseEntity<List<OfficeReferral>> updateAllDescriptions() {
        access.denyLegacyWrite();
        List<OfficeReferral> response = officeReferralService.updateDescriptions();

        return ResponseEntity
                .accepted()
                .body(response);
    }
}
