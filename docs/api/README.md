# HTTP API

This reference describes the requests issued and response fields consumed by the client. It is not a complete server schema: unless explicitly described as required by the client, field presence, nullability, accepted values and server-side validation are unspecified. Examples use synthetic values.

## Common behavior

The main origin is `https://api.bilimclass.kz`. Except for authentication, journal and spreadsheet requests described in the linked sections, requests are GETs with an empty body, `Accept: application/json`, `Authorization: Bearer <access_token>`, `X-Localization: ru` and the client's Android browser User-Agent. If `schoolId` is present in the request context, it is also sent as the `x-school-id` header. Context query parameters are URL-encoded. The client requires a JSON content type for successful JSON responses; 401 maps to unauthorized, 403 to forbidden, and 5xx to a server error. These are client interpretations, not an exhaustive server error contract.

The application generally supplies `schoolId` and `eduYear` from the login response. The additional parameters listed for each endpoint are the ones constructed by the application, not a claim that the server requires them. Generic gateway callers can supply other query parameters. JSON fields not listed in this reference may exist.

## Sections

- [Authentication](authentication.md)
- [Diary, grades and schedule](diary-grades-schedule.md)
- [Homework](homework.md)
- [Journal](journal.md)
- [Grade comparison](grade-comparison.md)
- [System](system.md)
