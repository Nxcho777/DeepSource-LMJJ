package cl.duoc.deepsource.projects;

import cl.duoc.deepsource.security.Actor;
import cl.duoc.deepsource.security.BusinessStore;
import cl.duoc.deepsource.security.FirebaseIdentity;
import cl.duoc.deepsource.security.Role;
import cl.duoc.deepsource.security.WorkspacePush;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuthException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AccountController {
    private final BusinessStore store;
    private final FirebaseIdentity identity;

    private final WorkspacePush push;

    AccountController(BusinessStore store, FirebaseIdentity identity, WorkspacePush push) {
        this.store = store;
        this.identity = identity;
        this.push = push;
    }

    @GetMapping("/api/v1/accounts/me")
    Profile me() {
        var actor = Actor.current();
        var ref = store.profiles().document(actor.uid());
        return store.transaction(tx -> {
            var saved = tx.get(ref).get();
            var name = saved.exists() ? saved.getString("name") : actor.name();
            var profile = new Profile(actor.uid(), name, actor.email(), actor.role());
            if (!saved.exists() || !actor.email().equals(saved.getString("email")) ||
                    !actor.role().name().equals(saved.getString("role"))) {
                tx.set(ref, data(profile));
            }
            return profile;
        });
    }

    @PutMapping("/api/v1/accounts/me/profile")
    Profile setProfile(@RequestBody ProfileRequest request) {
        var actor = Actor.current();
        var name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty() || name.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid profile name");
        }
        var profile = new Profile(actor.uid(), name, actor.email(), actor.role());
        BusinessStore.await(store.profiles().document(actor.uid()).set(data(profile)));
        return profile;
    }

    private static Map<String, Object> data(Profile profile) {
        return Map.of("name", profile.name(), "email", profile.email(), "role", profile.role().name());
    }

    @GetMapping("/api/v1/accounts")
    ResponseEntity<FirebaseIdentity.AccountPage> accounts(@RequestParam(defaultValue = "") String q,
                                                        @RequestParam(required = false) String cursor) {
        Actor.current().requireAdmin();
        if (q.length() > 254 || (cursor != null && (cursor.isBlank() || cursor.length() > 2048))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid directory query");
        }
        try {
            var page = identity.accounts(q.strip().toLowerCase(Locale.ROOT), cursor);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(page);
        } catch (FirebaseAuthException error) {
            if (error.getErrorCode() == com.google.firebase.ErrorCode.INVALID_ARGUMENT) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid directory cursor");
            }
            throw accountError(error);
        }
    }

    @GetMapping("/api/v1/accounts/{uid}/assignments")
    ResponseEntity<AccountAssignments> assignments(@PathVariable String uid) {
        Actor.current().requireAdmin();
        validateUid(uid);
        var account = directoryAccount(uid);
        var ids = BusinessStore.await(store.memberships().whereEqualTo("uid", uid).get()).getDocuments().stream()
                .map(row -> row.getString("projectId")).filter(java.util.Objects::nonNull).distinct().sorted().toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AccountAssignments(account, ids));
    }

    @PutMapping("/api/v1/accounts/{uid}/role")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setRole(@PathVariable String uid, @RequestBody RoleRequest request) {
        var actor = Actor.current();
        actor.requireAdmin();
        validateUid(uid);
        if (actor.uid().equals(uid) || request.role() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid role change");
        }
        try {
            identity.setRole(uid, request.role());
        } catch (FirebaseAuthException error) {
            throw accountError(error);
        }
    }

    @PutMapping("/api/v1/projects/{projectId}/assignments/{uid}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assign(@PathVariable String projectId, @PathVariable String uid, @RequestBody Assignment request) {
        var actor = Actor.current();
        actor.requireAdmin();
        validateUid(uid);
        if (request.assigned() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Assignment state is required");
        }
        boolean disabled = directoryAccount(uid).disabled();
        if (request.assigned() && disabled) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account is disabled");
        }
        boolean changed = store.transaction(tx -> {
            var project = store.readProject(tx, actor, projectId);
            if (request.assigned() && BusinessStore.flag(project, "archived")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid assignment");
            }
            var ref = store.membership(projectId, uid);
            if (tx.get(ref).get().exists() == request.assigned()) return false;
            if (request.assigned()) tx.set(ref, Map.of("projectId", projectId, "uid", uid));
            else tx.delete(ref);
            return true;
        });
        if (changed) push.assignment(uid);
    }

    private FirebaseIdentity.DirectoryAccount directoryAccount(String uid) {
        try {
            return identity.directoryAccount(uid);
        } catch (FirebaseAuthException error) {
            throw accountError(error);
        }
    }

    private static ResponseStatusException accountError(FirebaseAuthException error) {
        var status = error.getAuthErrorCode() == AuthErrorCode.USER_NOT_FOUND
                ? HttpStatus.NOT_FOUND : HttpStatus.SERVICE_UNAVAILABLE;
        return new ResponseStatusException(status, "Account operation unavailable");
    }

    private static void validateUid(String uid) {
        if (!uid.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid uid");
        }
    }

    record Profile(String uid, String name, String email, Role role) {}
    record ProfileRequest(String name) {}
    record Assignment(Boolean assigned) {}
    record RoleRequest(Role role) {}
    record AccountAssignments(FirebaseIdentity.DirectoryAccount account, List<String> projectIds) {}
}
