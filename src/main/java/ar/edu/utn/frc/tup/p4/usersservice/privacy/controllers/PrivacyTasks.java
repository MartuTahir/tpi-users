package ar.edu.utn.frc.tup.p4.usersservice.privacy.controllers;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TaskResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.dto.PrivacyDtos.TasksResponse;
import ar.edu.utn.frc.tup.p4.usersservice.privacy.notifications.PrivacyTaskService;

import java.util.List;
import java.util.UUID;

/** Builds the "My pending items" body. */
final class PrivacyTasks {

    private PrivacyTasks() {
    }

    /**
     * @param tasks    the task service
     * @param userId   the admin
     * @param openOnly only open tasks
     * @return the tasks and how many are open
     */
    static TasksResponse of(PrivacyTaskService tasks, UUID userId, boolean openOnly) {
        List<TaskResponse> list = tasks.mine(userId, openOnly).stream()
                .map(task -> new TaskResponse(task.id(), task.taskType(), task.referenceId(),
                        task.status(), task.urgent(), task.dueAt(), task.createdAt())).toList();
        long open = openOnly ? list.size() : tasks.mine(userId, true).size();
        return new TasksResponse(open, list);
    }
}
