package com.ice.iceenglish.modules.account;

import com.ice.iceenglish.modules.account.AccountDtos.AccountRow;
import com.ice.iceenglish.modules.account.AccountDtos.InviteRequest;
import com.ice.iceenglish.modules.account.AccountDtos.IssuedLink;
import com.ice.iceenglish.modules.account.AccountDtos.RoleRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/accounts")
@PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
@RequiredArgsConstructor
public class AccountAdminController {

    private final AccountAdminService service;

    @GetMapping
    public List<AccountRow> list(@RequestParam(defaultValue = "MEMBER") String role,
            @RequestParam(required = false) String keyword) {
        return service.list(role, keyword);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IssuedLink invite(@RequestBody InviteRequest request) {
        return service.invite(request);
    }

    @PostMapping("/{id}/link")
    public IssuedLink reissue(@PathVariable UUID id) {
        return service.reissue(id);
    }

    @PatchMapping("/{id}/role")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeRole(@PathVariable UUID id, @RequestBody RoleRequest request) {
        service.changeRole(id, request.role());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMember(@PathVariable UUID id) {
        service.deleteMember(id);
    }
}
