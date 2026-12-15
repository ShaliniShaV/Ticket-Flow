package com.autoassign.controller;

import com.autoassign.model.Employee;
import com.autoassign.service.AuthService;
import com.autoassign.service.TaskService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.net.URI;

/** Punch in / punch out for every logged in user (admin, team lead, employee). */
@Controller
public class PunchController {

    private final AuthService auth;
    private final TaskService service;

    public PunchController(AuthService auth, TaskService service) {
        this.auth = auth;
        this.service = service;
    }

    /** Go back to the page the click came from (same site path only). */
    private String back(String referer) {
        try {
            if (referer != null && !referer.isEmpty()) {
                URI u = URI.create(referer);
                String path = u.getRawPath();
                if (path != null && path.startsWith("/") && !path.startsWith("//")) {
                    return "redirect:" + path + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
                }
            }
        } catch (IllegalArgumentException ignored) {
            // fall through
        }
        return "redirect:/";
    }

    private Employee me(HttpSession session) {
        Employee me = auth.current(session);
        if (me == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login first");
        return me;
    }

    @PostMapping("/punch/in")
    public String in(@RequestHeader(name = "Referer", required = false) String referer,
                     HttpSession session, RedirectAttributes ra) {
        ra.addFlashAttribute("msg", service.punchIn(me(session)));
        return back(referer);
    }

    @PostMapping("/punch/out")
    public String out(@RequestHeader(name = "Referer", required = false) String referer,
                      HttpSession session, RedirectAttributes ra) {
        ra.addFlashAttribute("msg", service.punchOut(me(session)));
        return back(referer);
    }
}
