package vn.cdio;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {
    @Value("${app.demo-data}") boolean demo;

    @GetMapping("/login") String login(Model model) { model.addAttribute("demo", demo); return "login"; }
    @GetMapping({"/", "/scan", "/present/{id}"}) String app(Model model) { model.addAttribute("demo", demo); return "app"; }
}
