# System

[HTTP API](README.md)

The following GETs use the main origin and common behavior, with application context parameters such as `schoolId` and `eduYear`:

- `/api/v4/os/system/education-years`
- `/api/v4/os/system/settings`
- `/api/v4/os/system/related-children`

The client accepts `data` as an object or array, and records object keys or array count. Item fields and their meaning are unspecified; no nonempty response schema is assumed.
