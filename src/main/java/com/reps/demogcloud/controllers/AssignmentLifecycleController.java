package com.reps.demogcloud.controllers;

import com.reps.demogcloud.services.AssignmentLifecycleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor
@RequestMapping("/assignments/v1/cases")
public class AssignmentLifecycleController {
    private final AssignmentLifecycleService lifecycle;
    @GetMapping("/reflections")
    public java.util.List<AssignmentLifecycleService.ReflectionTask> reflections(
            @RequestParam(defaultValue = "false") boolean history) { return lifecycle.reflections(history); }

    @GetMapping("/{id}") public AssignmentLifecycleService.View get(@PathVariable String id) { return lifecycle.view(id); }
    @PutMapping("/{id}/{operation}") public AssignmentLifecycleService.View change(@PathVariable String id,@PathVariable String operation,
            @RequestBody AssignmentLifecycleService.Command command) { return lifecycle.change(id,operation,command); }
}
