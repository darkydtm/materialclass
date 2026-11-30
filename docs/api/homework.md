# Homework

[HTTP API](README.md)

| GET path | Application query parameters beyond `schoolId`, `eduYear` | Response body consumed |
| --- | --- | --- |
| `/api/v4/os/clientoffice/homeworks/monthly/list` | `studentGroupUuid` when available | `data` array of objects with `uuid`, `subjectName`, `theme` or `currentLessonTheme`, `body`, `date`, `hasFiles`. |
| `/api/v4/os/clientoffice/homeworks/simple-homework/info` | `homeworkUuid` | `data` object with `subjectName`, `groupName`, `date`, `dateExpired`, `themeName`, `homeworkBody`, `teacherFio`. |
