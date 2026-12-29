#pragma once

#include "core/input.h"
#include <cstdint>
#include <string>
#include <utility>
#include <vector>

namespace netplay {

enum class Role {
    None,
    Host,
    Client
};

enum class Status {
    Disconnected,
    Listening,
    Connecting,
    Connected
};

void Init();
void Shutdown();

// Control de conexión
bool StartHost(uint16_t port);
bool ConnectClient(const std::string& host_ip, uint16_t port);
void Stop();

// Consultas de estado
Role GetRole();
Status GetStatus();
bool IsConnected();
int GetPingMs();
std::string GetPeerAddress();
const std::vector<std::pair<std::string, std::string>>& GetLocalIps();

// Ciclo de red por frame
void Update();
void SendLocalPad(const input::Pad& pad);
bool GetRemotePad(input::Pad& out_pad);

// Dibujar interfaz dentro del menú F1
void DrawImGui(bool is_es);

}  // namespace netplay
