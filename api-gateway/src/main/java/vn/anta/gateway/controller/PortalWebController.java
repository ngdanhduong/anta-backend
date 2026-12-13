package vn.anta.gateway.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Routes web browsers to the React SPA hosted on API Gateway. */
@Controller
public class PortalWebController {

    @GetMapping({
            "/portal", "/portal/**",
            "/admin", "/admin/**",
            "/owner", "/owner/**"
    })
    public String forwardSpa() {
        return "forward:/index.html";
    }
}
