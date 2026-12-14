package cl.duoc.deepsource.data.repository

import androidx.room.withTransaction
import cl.duoc.deepsource.data.local.*
import cl.duoc.deepsource.data.mock.MockData

fun testRepository(database: DeepSourceDatabase) = DeepSourceRepository(database) {
    val dao = database.dao()
        database.withTransaction {
            if (!dao.isSeeded()) {
                if (dao.businessRowCount() == 0) {
                    // These minutes already include the historical seed entry; do not add it again.
                    dao.insertUsers(MockData.users.map { it.toEntity() })
                    dao.insertProjects(MockData.projects.map { it.toEntity() })
                    dao.insertTimeEntries(MockData.timeEntries.map { it.toEntity() })
                    MockData.projects.forEach { project ->
                        dao.insertTask(ProjectTaskEntity("general-" + project.id, project.id, "Trabajo general", "Tarea inicial del proyecto", project.totalMinutes))
                    }
                    dao.insertTask(ProjectTaskEntity("demo-task-project-1-1", "project-1", "Diseño de interfaz", "Diseñar pantallas y componentes de Atlas", 600))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-1-2", "project-1", "Desarrollo de funcionalidades", "Implementar módulos de Atlas", 1200))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-1-3", "project-1", "Pruebas y documentación", "Validar funcionalidades y documentar", 600))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-2-1", "project-2", "Diseño móvil", "Diseñar la experiencia de App Boreal", 900))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-2-2", "project-2", "Desarrollo Android", "Implementar pantallas y lógica móvil", 1800))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-2-3", "project-2", "Pruebas de aplicación", "Validación y correcciones", 900))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-3-1", "project-3", "Diseño del portal", "Diseñar vistas de Portal Nova", 600))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-3-2", "project-3", "Desarrollo web", "Implementar funcionalidades del portal", 1800))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-3-3", "project-3", "Integración y pruebas", "Integraciones y validación", 600))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-4-1", "project-4", "Modelado CRM", "Definir entidades y procesos del CRM", 1200))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-4-2", "project-4", "Implementación CRM", "Construir módulos y flujos", 2400))
                    dao.insertTask(ProjectTaskEntity("demo-task-project-4-3", "project-4", "Pruebas y entrega", "Verificar y documentar la solución", 1800))
                }
                dao.markSeeded(SeedStateEntity())
            }
        }
}
