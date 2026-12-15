package com.autoassign.controller;

import com.autoassign.model.Employee;
import com.autoassign.service.AuthService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @GetMapping("/")
    public String home(HttpSession session) {
        Employee me = auth.current(session);
        if (me == null) return "redirect:/login";
        return AuthService.isManager(me) ? "redirect:/dashboard" : "redirect:/my";
    }

    @GetMapping("/login")
    public String loginPage() {
        return "login";
    }

    @PostMapping("/login")
    public String login(@RequestParam("email") String email, @RequestParam("password") String password, HttpSession session, Model model) {
        Employee e = auth.login(email, password);
        if (e == null) {
            model.addAttribute("error", "Wrong email or password");
            return "login";
        }
        session.setAttribute(AuthService.SESSION_KEY, e.getId());
        return "redirect:/";
    }

    @GetMapping("/logout")
    public String logout(HttpSession session) {
        session.invalidate();
        return "redirect:/login";
    }
}
