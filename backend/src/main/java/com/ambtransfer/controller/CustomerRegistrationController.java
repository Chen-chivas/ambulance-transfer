package com.ambtransfer.controller;

import com.ambtransfer.dao.db.staff.StaffMapper;
import com.ambtransfer.entity.Staff;
import com.ambtransfer.exception.BusinessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
public class CustomerRegistrationController {
    private final StaffMapper staff;
    private final PasswordEncoder passwords;
    public CustomerRegistrationController(StaffMapper staff,PasswordEncoder passwords) { this.staff=staff; this.passwords=passwords; }
    public record Registration(@NotBlank @Pattern(regexp="[A-Za-z0-9_.-]{3,50}") String username,
        @NotBlank @Size(min=10,max=72) String password,@NotBlank @Size(max=50) String name,
        @NotBlank @Pattern(regexp="[0-9+() -]{5,30}") String phone) {}
    @PostMapping("/api/auth/register") @ResponseStatus(HttpStatus.CREATED)
    public void register(@Valid @RequestBody Registration r) {
        if (r.password().getBytes(StandardCharsets.UTF_8).length>72) throw new BusinessException("密码最多 72 字节");
        var s=new Staff(); s.username=r.username(); s.passwordHash=passwords.encode(r.password()); s.name=r.name().trim();
        s.phone=r.phone(); s.role="CUSTOMER"; staff.insert(s);
    }
}
