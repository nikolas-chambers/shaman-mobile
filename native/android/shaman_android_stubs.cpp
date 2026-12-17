// Parts of shaman-cli that need OpenSSL or a desktop browser, which the mobile build leaves out:
// MCP OAuth sign-in (remote MCP servers then connect without stored OAuth tokens).
#include "shaman/mcp/oauth.hpp"

namespace shaman::mcp::oauth {
std::optional<std::string> access_token(const std::string&, const McpServerConfig&) { return std::nullopt; }
Result<void> login(const std::string&, const McpServerConfig&) { return fail("MCP sign-in is not available on the phone yet"); }
Result<void> logout(const std::string&) { return {}; }
bool has_tokens(const std::string&) { return false; }
}  // namespace shaman::mcp::oauth
