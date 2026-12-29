#include "netplay.h"
#include "core/log.h"
#include <imgui.h>

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <winsock2.h>
#include <ws2tcpip.h>

#include <atomic>
#include <chrono>
#include <cstring>
#include <mutex>
#include <vector>

namespace netplay {

namespace {

constexpr uint32_t kMagic = 0x42524E50;  // 'BRNP' (Bloody Roar NetPlay)

#ifndef SIO_UDP_CONNRESET
#define SIO_UDP_CONNRESET 0x9800000C
#endif

enum PacketType : uint8_t {
    PKT_HANDSHAKE_PING = 1,
    PKT_HANDSHAKE_PONG = 2,
    PKT_INPUT          = 3,
    PKT_DISCONNECT     = 4,
};

#pragma pack(push, 1)
struct PacketHeader {
    uint32_t magic;
    uint8_t  type;
    uint32_t seq;
    uint32_t send_time;
};

struct InputPacket {
    PacketHeader header;
    bool     connected;
    uint16_t buttons;
    uint8_t  analog[8];
    int16_t  lx, ly, rx, ry;
};
#pragma pack(pop)

std::mutex g_lock;
bool g_wsa_initialized = false;
SOCKET g_socket = INVALID_SOCKET;

Role g_role = Role::None;
Status g_status = Status::Disconnected;

sockaddr_in g_peer_addr{};
bool g_has_peer = false;

uint32_t g_send_seq = 0;
uint32_t g_last_recv_time = 0;
uint32_t g_last_ping_send_time = 0;
int g_ping_ms = 0;

input::Pad g_remote_pad{};
bool g_has_remote_pad = false;

std::vector<std::pair<std::string, std::string>> g_local_ips;
bool g_ips_scanned = false;

// Buffers para ImGui
char g_ui_ip[64] = "127.0.0.1";
int g_ui_port = 7777;
Role g_ui_selected_role = Role::None;

uint32_t GetTimeMs() {
    return (uint32_t)GetTickCount();
}

void EnsureWsa() {
    if (!g_wsa_initialized) {
        WSADATA wsa;
        if (WSAStartup(MAKEWORD(2, 2), &wsa) == 0) {
            g_wsa_initialized = true;
        }
    }
}

void RefreshLocalIpsInternal() {
    EnsureWsa();
    g_local_ips.clear();

    char hostname[256];
    if (gethostname(hostname, sizeof(hostname)) != 0) {
        g_local_ips.push_back({"127.0.0.1", "Red Local"});
        return;
    }

    addrinfo hints{};
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_DGRAM;
    addrinfo* res = nullptr;

    if (getaddrinfo(hostname, nullptr, &hints, &res) == 0) {
        for (addrinfo* p = res; p != nullptr; p = p->ai_next) {
            sockaddr_in* sin = (sockaddr_in*)p->ai_addr;
            char ip_str[INET_ADDRSTRLEN];
            if (inet_ntop(AF_INET, &sin->sin_addr, ip_str, sizeof(ip_str))) {
                std::string ip(ip_str);
                std::string tag = "Red";

                if (ip.rfind("192.168.", 0) == 0) {
                    tag = "Red Local (LAN)";
                } else if (ip.rfind("10.", 0) == 0 || ip.rfind("172.", 0) == 0 ||
                           ip.rfind("25.", 0) == 0 || ip.rfind("26.", 0) == 0) {
                    tag = "Red Virtual / VPN";
                } else if (ip == "127.0.0.1") {
                    tag = "Mismo equipo";
                }

                g_local_ips.push_back({ip, tag});
            }
        }
        freeaddrinfo(res);
    }

    if (g_local_ips.empty()) {
        g_local_ips.push_back({"127.0.0.1", "Red Local"});
    }
    g_ips_scanned = true;
}

void CloseSocketInternal() {
    if (g_socket != INVALID_SOCKET) {
        if (g_has_peer) {
            PacketHeader pkt{};
            pkt.magic = kMagic;
            pkt.type = PKT_DISCONNECT;
            pkt.seq = ++g_send_seq;
            pkt.send_time = GetTimeMs();
            sendto(g_socket, (const char*)&pkt, sizeof(pkt), 0, (sockaddr*)&g_peer_addr, sizeof(g_peer_addr));
        }
        closesocket(g_socket);
        g_socket = INVALID_SOCKET;
    }
    g_has_peer = false;
    g_status = Status::Disconnected;
    g_ping_ms = 0;
    g_has_remote_pad = false;
    std::memset(&g_remote_pad, 0, sizeof(g_remote_pad));
}

}  // namespace

void Init() {
    EnsureWsa();
    RefreshLocalIpsInternal();
}

void Shutdown() {
    Stop();
    if (g_wsa_initialized) {
        WSACleanup();
        g_wsa_initialized = false;
    }
}

bool StartHost(uint16_t port) {
    std::lock_guard<std::mutex> lock(g_lock);
    EnsureWsa();
    CloseSocketInternal();

    g_socket = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (g_socket == INVALID_SOCKET) {
        LOGE("netplay: error al crear socket UDP para host");
        return false;
    }

    u_long non_blocking = 1;
    ioctlsocket(g_socket, FIONBIO, &non_blocking);

    BOOL reuse = TRUE;
    setsockopt(g_socket, SOL_SOCKET, SO_REUSEADDR, (const char*)&reuse, sizeof(reuse));

    DWORD new_behavior = FALSE;
    DWORD bytes_returned = 0;
    WSAIoctl(g_socket, SIO_UDP_CONNRESET, &new_behavior, sizeof(new_behavior), NULL, 0, &bytes_returned, NULL, NULL);

    sockaddr_in bind_addr{};
    bind_addr.sin_family = AF_INET;
    bind_addr.sin_addr.s_addr = INADDR_ANY;
    bind_addr.sin_port = htons(port);

    if (bind(g_socket, (sockaddr*)&bind_addr, sizeof(bind_addr)) != 0) {
        LOGE("netplay: fallo al bindear puerto %u", port);
        closesocket(g_socket);
        g_socket = INVALID_SOCKET;
        return false;
    }

    g_role = Role::Host;
    g_status = Status::Listening;
    g_has_peer = false;
    g_last_recv_time = GetTimeMs();
    LOGI("netplay: Host escuchando en el puerto UDP %u", port);
    return true;
}

bool ConnectClient(const std::string& host_ip, uint16_t port) {
    std::lock_guard<std::mutex> lock(g_lock);
    EnsureWsa();
    CloseSocketInternal();

    g_socket = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (g_socket == INVALID_SOCKET) {
        LOGE("netplay: error al crear socket UDP para cliente");
        return false;
    }

    u_long non_blocking = 1;
    ioctlsocket(g_socket, FIONBIO, &non_blocking);

    DWORD new_behavior = FALSE;
    DWORD bytes_returned = 0;
    WSAIoctl(g_socket, SIO_UDP_CONNRESET, &new_behavior, sizeof(new_behavior), NULL, 0, &bytes_returned, NULL, NULL);

    sockaddr_in peer{};
    peer.sin_family = AF_INET;
    peer.sin_port = htons(port);
    if (inet_pton(AF_INET, host_ip.c_str(), &peer.sin_addr) <= 0) {
        LOGE("netplay: direccion IP invalida '%s'", host_ip.c_str());
        closesocket(g_socket);
        g_socket = INVALID_SOCKET;
        return false;
    }

    g_peer_addr = peer;
    g_has_peer = true;
    g_role = Role::Client;
    g_status = Status::Connecting;
    uint32_t now = GetTimeMs();
    g_last_recv_time = now;
    g_last_ping_send_time = now;

    PacketHeader ping{};
    ping.magic = kMagic;
    ping.type = PKT_HANDSHAKE_PING;
    ping.seq = ++g_send_seq;
    ping.send_time = now;
    sendto(g_socket, (const char*)&ping, sizeof(ping), 0, (sockaddr*)&g_peer_addr, sizeof(g_peer_addr));

    LOGI("netplay: Cliente conectando a %s:%u", host_ip.c_str(), port);
    return true;
}

void Stop() {
    std::lock_guard<std::mutex> lock(g_lock);
    CloseSocketInternal();
    g_role = Role::None;
    LOGI("netplay: detenido");
}

Role GetRole() {
    std::lock_guard<std::mutex> lock(g_lock);
    return g_role;
}

Status GetStatus() {
    std::lock_guard<std::mutex> lock(g_lock);
    return g_status;
}

bool IsConnected() {
    std::lock_guard<std::mutex> lock(g_lock);
    return g_status == Status::Connected;
}

int GetPingMs() {
    std::lock_guard<std::mutex> lock(g_lock);
    return g_ping_ms;
}

std::string GetPeerAddress() {
    std::lock_guard<std::mutex> lock(g_lock);
    if (!g_has_peer) return "";
    char ip[INET_ADDRSTRLEN];
    inet_ntop(AF_INET, &g_peer_addr.sin_addr, ip, sizeof(ip));
    return std::string(ip) + ":" + std::to_string(ntohs(g_peer_addr.sin_port));
}

const std::vector<std::pair<std::string, std::string>>& GetLocalIps() {
    std::lock_guard<std::mutex> lock(g_lock);
    if (!g_ips_scanned) RefreshLocalIpsInternal();
    return g_local_ips;
}

void Update() {
    std::lock_guard<std::mutex> lock(g_lock);
    if (g_socket == INVALID_SOCKET || g_role == Role::None) return;

    uint32_t now = GetTimeMs();

    if (g_role == Role::Client && g_has_peer) {
        uint32_t interval = (g_status == Status::Connected) ? 2000 : 300;
        if (now - g_last_ping_send_time >= interval) {
            g_last_ping_send_time = now;
            PacketHeader ping{};
            ping.magic = kMagic;
            ping.type = PKT_HANDSHAKE_PING;
            ping.seq = ++g_send_seq;
            ping.send_time = now;
            sendto(g_socket, (const char*)&ping, sizeof(ping), 0, (sockaddr*)&g_peer_addr, sizeof(g_peer_addr));
        }
    }

    uint8_t buffer[512];
    sockaddr_in from{};
    int from_len = sizeof(from);

    while (true) {
        int bytes = recvfrom(g_socket, (char*)buffer, sizeof(buffer), 0, (sockaddr*)&from, &from_len);
        if (bytes <= 0) break;

        if (bytes < (int)sizeof(PacketHeader)) continue;

        const PacketHeader* hdr = (const PacketHeader*)buffer;
        if (hdr->magic != kMagic) continue;

        g_last_recv_time = now;

        switch (hdr->type) {
            case PKT_HANDSHAKE_PING: {
                if (g_role == Role::Host) {
                    g_peer_addr = from;
                    g_has_peer = true;
                    g_status = Status::Connected;

                    PacketHeader pong{};
                    pong.magic = kMagic;
                    pong.type = PKT_HANDSHAKE_PONG;
                    pong.seq = ++g_send_seq;
                    pong.send_time = hdr->send_time;
                    sendto(g_socket, (const char*)&pong, sizeof(pong), 0, (sockaddr*)&g_peer_addr, sizeof(g_peer_addr));
                }
                break;
            }

            case PKT_HANDSHAKE_PONG: {
                if (g_role == Role::Client) {
                    g_peer_addr = from;
                    g_has_peer = true;
                    g_status = Status::Connected;
                    if (hdr->send_time > 0 && now >= hdr->send_time) {
                        g_ping_ms = int(now - hdr->send_time);
                    }
                }
                break;
            }

            case PKT_INPUT: {
                if (bytes >= (int)sizeof(InputPacket)) {
                    const InputPacket* inp = (const InputPacket*)buffer;
                    g_remote_pad.connected = inp->connected;
                    g_remote_pad.buttons = inp->buttons;
                    std::memcpy(g_remote_pad.analog, inp->analog, sizeof(g_remote_pad.analog));
                    g_remote_pad.lx = inp->lx;
                    g_remote_pad.ly = inp->ly;
                    g_remote_pad.rx = inp->rx;
                    g_remote_pad.ry = inp->ry;
                    g_has_remote_pad = true;

                    if (inp->header.send_time > 0 && now >= inp->header.send_time) {
                        int rtt = int(now - inp->header.send_time);
                        if (rtt >= 0 && rtt < 1000) {
                            g_ping_ms = (g_ping_ms == 0) ? rtt : ((g_ping_ms * 3 + rtt) / 4);
                        }
                    }
                }
                break;
            }

            case PKT_DISCONNECT: {
                LOGI("netplay: rival envio senal de desconexion");
                if (g_role == Role::Host) {
                    g_has_peer = false;
                    g_status = Status::Listening;
                    g_has_remote_pad = false;
                } else if (g_role == Role::Client) {
                    g_status = Status::Connecting;
                    g_has_remote_pad = false;
                }
                break;
            }
        }
    }

    if (g_status == Status::Connected && (now - g_last_recv_time > 4000)) {
        LOGI("netplay: timeout de conexion con el rival");
        if (g_role == Role::Host) {
            g_has_peer = false;
            g_status = Status::Listening;
            g_has_remote_pad = false;
        } else if (g_role == Role::Client) {
            g_status = Status::Connecting;
            g_has_remote_pad = false;
        }
    }
}

void SendLocalPad(const input::Pad& pad) {
    std::lock_guard<std::mutex> lock(g_lock);
    if (g_socket == INVALID_SOCKET || !g_has_peer || g_status != Status::Connected) return;

    InputPacket pkt{};
    pkt.header.magic = kMagic;
    pkt.header.type = PKT_INPUT;
    pkt.header.seq = ++g_send_seq;
    pkt.header.send_time = GetTimeMs();

    pkt.connected = pad.connected;
    pkt.buttons = pad.buttons;
    std::memcpy(pkt.analog, pad.analog, sizeof(pkt.analog));
    pkt.lx = pad.lx;
    pkt.ly = pad.ly;
    pkt.rx = pad.rx;
    pkt.ry = pad.ry;

    sendto(g_socket, (const char*)&pkt, sizeof(pkt), 0, (sockaddr*)&g_peer_addr, sizeof(g_peer_addr));
}

bool GetRemotePad(input::Pad& out_pad) {
    std::lock_guard<std::mutex> lock(g_lock);
    if (!g_has_remote_pad || g_status != Status::Connected) return false;
    out_pad = g_remote_pad;
    return true;
}

void DrawImGui(bool is_es) {
    Update();

    Role current_role = GetRole();
    Status current_status = GetStatus();

    if (current_role != Role::None) {
        g_ui_selected_role = current_role;
    }

    ImGui::TextDisabled(is_es ? "Juega en red local (LAN) o a traves de una red virtual (VPN)."
                              : "Play over local network (LAN) or a virtual network (VPN).");

    ImGui::Spacing();

    const char* mode_labels_es[3] = {"Desactivado", "Crear Sala (Host - P1)", "Unirse a Sala (Cliente - P2)"};
    const char* mode_labels_en[3] = {"Disabled", "Host Room (P1)", "Join Room (Client - P2)"};
    const char** mode_labels = is_es ? mode_labels_es : mode_labels_en;

    int current_mode_idx = (int)g_ui_selected_role;
    if (ImGui::Combo(is_es ? "Modo Netplay##np_mode" : "Netplay Mode##np_mode", &current_mode_idx, mode_labels, 3)) {
        Role new_role = (Role)current_mode_idx;
        if (new_role != g_ui_selected_role) {
            Stop();
            g_ui_selected_role = new_role;
        }
    }

    ImGui::Spacing();

    if (g_ui_selected_role == Role::None) {
        ImGui::TextColored(ImVec4(0.7f, 0.7f, 0.7f, 1.0f),
                           is_es ? "El juego funcionara de forma normal (multijugador local en el mismo equipo)."
                                 : "The game will function normally (local multiplayer on the same PC).");
        return;
    }

    // Modo Host: Crear Sala
    if (g_ui_selected_role == Role::Host) {
        ImGui::TextColored(ImVec4(0.95f, 0.70f, 0.20f, 1.0f), is_es ? "[MODO HOST - JUGADOR 1]" : "[HOST MODE - PLAYER 1]");

        ImGui::Text(is_es ? "Direcciones IP de este equipo:"
                          : "IP addresses of this machine:");

        const auto& ips = GetLocalIps();
        for (const auto& [ip, tag] : ips) {
            ImGui::BulletText("%s  ", ip.c_str());
            ImGui::SameLine();
            ImGui::TextDisabled("(%s)", tag.c_str());
        }

        ImGui::Spacing();
        ImGui::SetNextItemWidth(120);
        ImGui::InputInt(is_es ? "Puerto UDP##host_port" : "UDP Port##host_port", &g_ui_port);
        if (g_ui_port < 1024) g_ui_port = 7777;

        ImGui::Spacing();

        if (current_status == Status::Disconnected) {
            if (ImGui::Button(is_es ? "Abrir Sala##btn_host" : "Open Room##btn_host", ImVec2(180, 0))) {
                StartHost((uint16_t)g_ui_port);
            }
        } else {
            if (ImGui::Button(is_es ? "Cerrar Sala##btn_stop_host" : "Close Room##btn_stop_host", ImVec2(180, 0))) {
                Stop();
            }
        }

        ImGui::Spacing();

        if (current_status == Status::Listening) {
            ImGui::TextColored(ImVec4(1.0f, 0.8f, 0.2f, 1.0f),
                               is_es ? "Estado: Esperando a que el Jugador 2 se conecte..."
                                     : "Status: Waiting for Player 2 to connect...");
        } else if (current_status == Status::Connected) {
            ImGui::TextColored(ImVec4(0.2f, 1.0f, 0.3f, 1.0f),
                               is_es ? "Estado: !Conectado con el Jugador 2!"
                                     : "Status: Connected with Player 2!");
            ImGui::Text(is_es ? "Rival: %s | Ping estimado: %d ms" : "Peer: %s | Estimated Ping: %d ms",
                        GetPeerAddress().c_str(), GetPingMs());
        }
    }

    // Modo Cliente: Unirse a Sala
    else if (g_ui_selected_role == Role::Client) {
        ImGui::TextColored(ImVec4(0.35f, 0.75f, 1.0f, 1.0f), is_es ? "[MODO CLIENTE - JUGADOR 2]" : "[CLIENT MODE - PLAYER 2]");

        ImGui::SetNextItemWidth(220);
        ImGui::InputText(is_es ? "IP del Host##client_ip" : "Host IP##client_ip", g_ui_ip, sizeof(g_ui_ip));

        ImGui::SetNextItemWidth(120);
        ImGui::InputInt(is_es ? "Puerto UDP##client_port" : "UDP Port##client_port", &g_ui_port);
        if (g_ui_port < 1024) g_ui_port = 7777;

        ImGui::Spacing();

        if (current_status == Status::Disconnected) {
            if (ImGui::Button(is_es ? "Conectar##btn_client" : "Connect##btn_client", ImVec2(180, 0))) {
                ConnectClient(g_ui_ip, (uint16_t)g_ui_port);
            }
        } else {
            if (ImGui::Button(is_es ? "Desconectar##btn_stop_client" : "Disconnect##btn_stop_client", ImVec2(180, 0))) {
                Stop();
            }
        }

        ImGui::Spacing();

        if (current_status == Status::Connecting) {
            ImGui::TextColored(ImVec4(1.0f, 0.8f, 0.2f, 1.0f),
                               is_es ? "Estado: Conectando con el Host..."
                                     : "Status: Connecting to Host...");
        } else if (current_status == Status::Connected) {
            ImGui::TextColored(ImVec4(0.2f, 1.0f, 0.3f, 1.0f),
                               is_es ? "Estado: !Conectado al Host! Eres el Jugador 2."
                                     : "Status: Connected to Host! You are Player 2.");
            ImGui::Text(is_es ? "Host: %s | Ping estimado: %d ms" : "Host: %s | Estimated Ping: %d ms",
                        GetPeerAddress().c_str(), GetPingMs());
        } else if (current_status == Status::Disconnected) {
            ImGui::TextDisabled(is_es ? "Estado: Desconectado" : "Status: Disconnected");
        }
    }

    ImGui::Spacing();
    ImGui::Separator();
    ImGui::Spacing();

    ImGui::TextColored(ImVec4(0.9f, 0.9f, 0.3f, 1.0f), is_es ? "Instrucciones de conexion:" : "Connection Instructions:");
    if (is_es) {
        ImGui::BulletText("1. Ambos jugadores deben estar conectados a la misma red (local o virtual).");
        ImGui::BulletText("2. El Jugador 1 abre la sala y comparte su direccion IP.");
        ImGui::BulletText("3. El Jugador 2 introduce la IP y pulsa Conectar.");
        ImGui::BulletText("4. Al aparecer '!Conectado!', cierren este menu (F1) y jueguen en modo VERSUS.");
        ImGui::BulletText("5. El Host controla al Jugador 1 (izquierda) y el Cliente al Jugador 2 (derecha).");
    } else {
        ImGui::BulletText("1. Both players must be connected to the same network (local or virtual).");
        ImGui::BulletText("2. Player 1 opens the room and shares their IP address.");
        ImGui::BulletText("3. Player 2 enters the IP address and clicks Connect.");
        ImGui::BulletText("4. Once 'Connected!' appears, close this menu (F1) and play in VERSUS mode.");
        ImGui::BulletText("5. The Host controls Player 1 (left) and the Client controls Player 2 (right).");
    }
}

}  // namespace netplay
#else
namespace netplay {
void Init() {}
void Shutdown() {}
bool StartHost(uint16_t) { return false; }
bool ConnectClient(const std::string&, uint16_t) { return false; }
void Stop() {}
Role GetRole() { return Role::None; }
Status GetStatus() { return Status::Disconnected; }
bool IsConnected() { return false; }
int GetPingMs() { return 0; }
std::string GetPeerAddress() { return {}; }
const std::vector<std::pair<std::string, std::string>>& GetLocalIps() {
    static std::vector<std::pair<std::string, std::string>> empty;
    return empty;
}
void Update() {}
void SendLocalPad(const input::Pad&) {}
bool GetRemotePad(input::Pad&) { return false; }
void DrawImGui(bool) {}
}  // namespace netplay
#endif
