# Grade comparison

[HTTP API](README.md)

`GET /api/mobile/comparison/classroom/lesson` sends query parameters `uuid` and `type`; the client accepts `type` values `formattedScore`, `sor`, or `soch`. It sends `schoolId` as `x-school-id` when available, not in the query. A 404 is treated as empty.

The JSON response requires `studentMark` as an object and `otherMarks` as an array. `maxScore` and each `score` are integer or null, `grade` is string or null, and each `otherMarks` entry has a nonnegative integer `count`.

```json
{"maxScore":10,"studentMark":{"score":8,"grade":"4"},"otherMarks":[{"score":7,"grade":"4","count":3}]}
```
