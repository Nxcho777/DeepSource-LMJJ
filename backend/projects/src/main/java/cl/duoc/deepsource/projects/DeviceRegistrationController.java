package cl.duoc.deepsource.projects;

import cl.duoc.deepsource.security.Actor;
import cl.duoc.deepsource.security.DeviceSubscriptions;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class DeviceRegistrationController {
    private final DeviceSubscriptions devices;

    DeviceRegistrationController(DeviceSubscriptions devices) { this.devices = devices; }

    @PutMapping("/api/v1/accounts/me/push-installation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void bind(@RequestBody Registration registration) {
        devices.bind(Actor.current().uid(), registration.installationKey(), registration.token(), registration.binding());
    }

    @PostMapping("/api/v1/accounts/me/push-installation/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@RequestBody Registration registration) {
        devices.remove(Actor.current().uid(), registration.installationKey(), registration.binding());
    }

    record Registration(String installationKey, String token, String binding) {}
}
