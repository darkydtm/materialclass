# HTTP API

This reference describes the requests issued and response fields consumed by the client. It is not a complete server schema: unless explicitly described as required by the client, field presence, nullability, accepted values and server-side validation are unspecified. Examples use synthetic values.

## Common behavior

The main origin is `https://api.bilimclass.kz`. Except for authentication, journal and spreadsheet requests described below, requests are GETs with an empty body, `Accept: application/json`, `Authorization: Bearer <access_token>`, `X-Localization: ru` and the client's Android browser User-Agent. If `schoolId` is present in the request context, it is also sent as the `x-school-id` header. Context query parameters are URL-encoded. The client requires a JSON content type for successful JSON responses; 401 maps to unauthorized, 403 to forbidden, and 5xx to a server error. These are client interpretations, not an exhaustive server error contract.

The application generally supplies `schoolId` and `eduYear` from the login response. The additional parameters listed for each endpoint are the ones constructed by the application, not a claim that the server requires them. Generic gateway callers can supply other query parameters. JSON fields not listed below may exist.

## Authentication

### POST /api/v2/os/login

Headers include `Accept: application/json`, `Content-Type: application/json`, `X-Localization: ru`, `X-Mathrix` (client device identifier), `Origin: https://www.bilimclass.kz`, `Referer: https://www.bilimclass.kz/` and the client's User-Agent. The JSON request body is:

```json
{"login":"<login>","password":"<password>"}
```

The client requires nonblank string `access_token` and `refresh_token`, string `exp_time`, and object `user_info` with a nonblank string or numeric `userId`. `exp_time` is parsed as an instant or a UTC local date-time. An illustrative response is:

```json
{"access_token":"<token>","refresh_token":"<refresh-token>","exp_time":"2030-01-01T00:00:00Z","user_info":{"userId":"<user-id>","school_id":"<school-id>","group":{"id":"<group-id>"},"studentInfo":{"studentGroupUuids":["<group-uuid>"]},"school":{"eduYears":[{"eduYear":2030,"isCurrent":true}]}}}
```

Other consumed `user_info` fields include `surname`, `firstname`, `lastname`, `role`, `chatToken`, `school.name`, `school.region`, `group.name`, `studentInfo.studentSchoolUuid` and `studentInfo.studentGroupUuid`. The client identifies a student context using nonblank `school_id`, `group.id`, a `studentInfo` object and an `isCurrent: true` school education year. This is client-side identity handling, not a server role guarantee. Login 401 maps to invalid credentials and 403 to a disallowed role.

### POST /api/v2/os/refresh_token

Uses the same headers as login and body `{"refreshToken":"<refresh-token>"}`. The client requires response strings `access_token`, `refresh_token` and `exp_time` in the same format as login; 401 and 403 require login again.

### GET /api/logout

The client sends `soft=0` in addition to its context query. It expects a successful JSON content type but does not interpret the response body.

## Diary, grades and schedule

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

## Homework

| GET path | Application query parameters beyond `schoolId`, `eduYear` | Response body consumed |
| --- | --- | --- |
| `/api/v4/os/clientoffice/homeworks/monthly/list` | `studentGroupUuid` when available | `data` array of objects with `uuid`, `subjectName`, `theme` or `currentLessonTheme`, `body`, `date`, `hasFiles`. |
| `/api/v4/os/clientoffice/homeworks/simple-homework/info` | `homeworkUuid` | `data` object with `subjectName`, `groupName`, `date`, `dateExpired`, `themeName`, `homeworkBody`, `teacherFio`. |

## Journal

`GET https://journal-service.bilimclass.kz/diary/quarter` sends `userId`, `dateFrom`, `dateTo` and one `studentGroupUuid` per request, when present in context. The client requires at least one group locally and sends separate requests for multiple groups. The date range generated by the application uses `YYYY-MM-DDT00:00:00.000Z`.

Headers include `Accept: application/json`, `Authorization: Bearer <chatToken-or-access_token>`, `external: 1`, the browser User-Agent, and the same Origin and Referer as login. The body is empty. The response has `data` as an object keyed by schedule identifier, or an empty array. Each object value can contain `scheduleUuid`, `attendance`, `formattedScore` (`mark`, `markMax`, `comment`), `sor`, `soch` and `po`; score objects can contain `mark`, `value` and `markMax`. A nonempty `data` array is not supported by the client. When some group requests fail, the client can return partial results.

Example response:

```json
{"data":{"<schedule-id>":{"formattedScore":{"mark":8,"markMax":10},"sor":{"mark":6,"markMax":10}}}}
```

## Grade comparison

`GET /api/mobile/comparison/classroom/lesson` sends query parameters `uuid` and `type`; the client accepts `type` values `formattedScore`, `sor`, or `soch`. It sends `schoolId` as `x-school-id` when available, not in the query. A 404 is treated as empty.

The JSON response requires `studentMark` as an object and `otherMarks` as an array. `maxScore` and each `score` are integer or null, `grade` is string or null, and each `otherMarks` entry has a nonnegative integer `count`.

```json
{"maxScore":10,"studentMark":{"score":8,"grade":"4"},"otherMarks":[{"score":7,"grade":"4","count":3}]}
```

## System

The following GETs use the main origin and common behavior, with application context parameters such as `schoolId` and `eduYear`:

- `/api/v4/os/system/education-years`
- `/api/v4/os/system/settings`
- `/api/v4/os/system/related-children`

The client accepts `data` as an object or array, and records object keys or array count. Item fields and their meaning are unspecified; no nonempty response schema is assumed.
