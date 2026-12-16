// The mobile core probe does no network I/O: the Java/Obj-C client speaks HTTP.
// This stub satisfies catalog.cpp's (unused-at-runtime) refresh path without
// dragging libcurl into the APK. If a real native HTTP path is added later,
// cross-compile curl for Android and drop this file.
#include "shaman/http/http.hpp"

namespace shaman::http {
Result<Response> send(const Request&) { return fail("http is not available in the mobile core"); }
Result<Response> stream(const Request&, const std::function<bool(std::string_view)>&) {
  return fail("http is not available in the mobile core");
}
int Response::retry_after_s() const { return 0; }
}  // namespace shaman::http
