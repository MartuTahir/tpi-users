package ar.edu.utn.frc.tup.p4.usersservice.auth.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Machine-to-machine lookup of the device signals used by the attendance alerts. */
@SuppressWarnings("PMD.CommentSize")
@Tag(name = "Auth (devices)",
     description = "Device history for the attendance suspicion alerts. Services only.")
@SecurityRequirement(name = OpenApiConfig.SERVICE_SCHEME)
@RestController
@RequestMapping("${app.api.private-path}/attendance")
public class DeviceSignalsController {

    /** Device history. */
    private final DeviceHistoryService devices;

    /**
     * @param deviceHistory device history
     */
    public DeviceSignalsController(DeviceHistoryService deviceHistory) {
        this.devices = deviceHistory;
    }

    /**
     * Tells what is known about the device a student confirms attendance from.
     *
     * @param request the student, the device, the session and the students already in the class
     * @return the signals, relative to the student's current session
     */
    @Operation(summary = "Device signals of a student (service scope `users.attendance-device.read`)",
               description = """
                        Machine-to-machine endpoint requiring authority `users.attendance-device.read`.
                        Persons and services without it receive `403 access-denied`.

                        The browser is identified by the random id of its `fu_did` cookie; the caller
                        sends it as `device_id`, or omits it when the browser sent none. A pair
                        (student, device) created by the login of the session in `session_id` does not
                        count as known: the answer says what was known BEFORE that login.

                        The device id is a random value the browser sends back, not signed: the signals
                        are hints for the professor, never proof of fraud.

                        **Wire fields (`snake_case`):** `known_devices_count`, `device_known_for_student`,
                        `device_used_by_other_student_ids`, `device_shared_in_class_with`,
                        `device_used_by_cohort_student`, `session_started_at` (`null` when the session is unknown).""")
    @ApiResponse(responseCode = "200", description = "The signals. An unknown device or session is not an error.")
    @ApiResponse(responseCode = "400", description = "`type`: `validation`.")
    @ApiResponse(responseCode = "403", description = "`type`: `access-denied`.")
    @PreAuthorize("hasAuthority('users.attendance-device.read')")
    @PostMapping("/device-signals")
    public DeviceSignalsResponse deviceSignals(@Valid @RequestBody DeviceSignalsRequest request) {
        return devices.signals(request);
    }
}
