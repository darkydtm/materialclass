# Authentication

[HTTP API](README.md)

## POST /api/v2/os/login

Headers include `Accept: application/json`, `Content-Type: application/json`, `X-Localization: ru`, `X-Mathrix` (client device identifier), `Origin: https://www.bilimclass.kz`, `Referer: https://www.bilimclass.kz/` and the client's User-Agent. The JSON request body is:

```json
{"login":"<login>","password":"<password>"}
```

The client requires nonblank string `access_token` and `refresh_token`, string `exp_time`, and object `user_info` with a nonblank string or numeric `userId`. `exp_time` is parsed as an instant or a UTC local date-time. An illustrative response is:

```json
{"access_token":"<token>","refresh_token":"<refresh-token>","exp_time":"2030-01-01T00:00:00Z","user_info":{"userId":"<user-id>","school_id":"<school-id>","group":{"id":"<group-id>"},"studentInfo":{"studentGroupUuids":["<group-uuid>"]},"school":{"eduYears":[{"eduYear":2030,"isCurrent":true}]}}}
```

Other consumed `user_info` fields include `surname`, `firstname`, `lastname`, `role`, `chatToken`, `school.name`, `school.region`, `group.name`, `studentInfo.studentSchoolUuid` and `studentInfo.studentGroupUuid`. The client identifies a student context using nonblank `school_id`, `group.id`, a `studentInfo` object and an `isCurrent: true` school education year. This is client-side identity handling, not a server role guarantee. Login 401 maps to invalid credentials and 403 to a disallowed role.

## POST /api/v2/os/refresh_token

Uses the same headers as login and body `{"refreshToken":"<refresh-token>"}`. The client requires response strings `access_token`, `refresh_token` and `exp_time` in the same format as login; 401 and 403 require login again.

## GET /api/logout

The client sends `soft=0` in addition to its context query. It expects a successful JSON content type but does not interpret the response body.
