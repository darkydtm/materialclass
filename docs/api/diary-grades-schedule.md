# Diary, grades and schedule

[HTTP API](README.md)

All paths in this section use the main origin. Except for the spreadsheet request, they use the common GET behavior. Response shapes show the fields consumed by the client, not complete schemas. Empty arrays generally produce an empty client result; diary weeks instead returns counts even when its arrays are empty.

| Path | Application query parameters beyond `schoolId`, `eduYear` | Response body consumed |
| --- | --- | --- |
| `/api/v4/os/clientoffice/diary/weeks` | None | `data.weeks` and `data.periods` arrays; each week object must contain `label` and `value`. |
| `/api/v4/os/clientoffice/diary` | `date`, `groupId` when available | `data.days` array of objects. |
| `/api/v4/os/clientoffice/diary/periods` | None | `data.periods` array of objects with `period`, `periodStart`, `periodEnd`. |
| `/api/v4/os/clientoffice/diary/subjects` | `periodType=quarter`, `period`, `groupId` when available | `data` array of subject objects. |
| `/api/v4/os/clientoffice/diary/year` | Caller-supplied context | `data.rows` array of year-grade objects. |
| `/api/v4/os/clientoffice/schedule` | `date`, `studentSchoolUuid` when available | `data.days` array of objects. |
| `/api/v4/os/clientoffice/diary/subjects/excel` | `periodType=quarter`, `period`, `groupId` when available | Spreadsheet bytes, not JSON. The request accepts `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`; the client accepts a content type containing `spreadsheet` or `excel`. |

Diary day fields consumed are `day`, `date`, `isHoliday` and `subjects`. Subject fields are `scheduleUuid`, `label`, `type`, `timeslot`, `cabinet`, `theme`, `teacherFio`, `homeworkBody`, `hasFiles`, `hasBooks`.

Subject-grade fields consumed are `subjectName`, `finalScore`, `scoreType` and `schedules`; schedule entries use `uuid`, `date`, `timeStart`, `markMax`, `type`. Year-grade rows use `subjectName`, `scoreType`, `attestations` (including `quarter1` through `quarter4`), `yearScores.finalScore`, `yearScores.yearScore` and `attendances.totalMissCount`. Scores can be strings, numbers, null, or objects containing `mark` or `value`; attestation objects may also contain `markMax`.

Schedule day fields include `dateFormat` or `date_label`, `isCurrent`, `isHoliday`, and `schedule`. Lesson fields include `scheduleUuid` or `uuid`; `subject`, `lesson` or `label`; `time` or `timeslot`; `cabinetNumber`, `roomNumber`, `classroom`, `room` or `cabinet`; `teacher` or `teacherFio`; `type`; `theme`, `currentLessonTheme` or `themeName`; and `homeworkBody`, `homework` or `body`. Some text fields may also be objects with a `name`, `title`, `label`, `body` or `fio` value.
