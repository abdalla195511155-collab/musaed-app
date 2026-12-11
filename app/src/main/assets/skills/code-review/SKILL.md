---
name: مراجعة كود
description: يراجع ملف أو تعديل ويلاقي المشاكل قبل التنسيق
---

# Code review

Order findings by severity and say where each one is (file + line).

1. Correctness: wrong logic, null/empty handling, off-by-one, concurrency.
2. Failure paths: timeouts, retries, partial writes, error messages a user sees.
3. Security: secrets in code, unchecked input, over-broad permissions.
4. Then readability, naming, dead code.

For each finding: what breaks, how to reproduce, the smallest fix. Say "no issues found"
when the code is clean instead of inventing nits.
