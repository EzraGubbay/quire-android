package com.ezragubbay.quire.testing

/** Serves the course list (`courses-list.json`) by path. */
fun MockWebServerRule.serveCourses() {
    serveFixture("courses", "courses-list.json")
}

/**
 * Serves one course's detail, sessions, files and notes by path, so the app's bundle refresh gets the right fixture
 * whatever order it asks in. Call again with other [files]/[notes] fixtures to swap them.
 */
fun MockWebServerRule.serveCourseBundle(
    slug: String = "signals-and-systems",
    files: String = "course-files.json",
    notes: String = "course-notes.json",
) {
    serveFixture("courses/$slug", "course-detail.json")
    serveFixture("courses/$slug/sessions", "course-sessions.json")
    serveFixture("courses/$slug/files", files)
    serveFixture("courses/$slug/notes", notes)
}

/** Answers the course's detail request with the not-found envelope (a failed detail stops that course's refresh). */
fun MockWebServerRule.serveCourseNotFound(slug: String) {
    serveFixture("courses/$slug", "error-not-found.json", code = 404)
}
