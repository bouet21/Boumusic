# 🖥️ Boumusic Desktop — Reproductor de Música Moderno y Ligero (Windows & Linux)

[![Release](https://img.shields.io/github/v/release/bouet21/Boumusic?color=00F5D4&label=Versi%C3%B3n%20Oficial%20v2.3.2)](https://github.com/bouet21/Boumusic/releases/latest)
[![Platform](https://img.shields.io/badge/Plataforma-Windows%20%7C%20Linux-7B2CBF)](#)
[![Compose Desktop](https://img.shields.io/badge/Compose%20Multiplatform-1.6.11-brightgreen)](https://www.jetbrains.com/lp/compose-multiplatform/)
[![Audio](https://img.shields.io/badge/Audio-Gapless%20%7C%20ReplayGain%20%7C%20Biquad%20EQ-00F5D4)](#)
[![RAM Usage](https://img.shields.io/badge/RAM-~250%20MB%20(Eficiente%20vs%20Electron)-success)](#)
[![Protocols](https://img.shields.io/badge/Protocolos-Subsonic%20%7C%20SMB%20%7C%20WebDAV%20%7C%20FTP-blue)](#)

**Boumusic Desktop** es un reproductor de música moderno y de alta fidelidad para ordenador (Windows y Linux) creado desde cero con **Compose Multiplatform (Kotlin)**. Ha sido diseñado para amantes de la música local, audiófilos y self-hosters que buscan una experiencia fluida, estética ciberpunk personalizable, cero publicidad, integración con el sistema operativo y conexión nativa a servidores **Subsonic / Navidrome / Jellyfin**, carpetas **SMB (Windows y Samba)** y servidores en la nube.

> 📱 **¿Buscas la versión móvil?** Visita el repositorio oficial de **[Boumusic Android (`bouet21/Boumusic-mobile`)](https://github.com/bouet21/Boumusic-mobile)** (compatible con Android 7–17).

---

## 📸 Capturas de Pantalla & Experiencia Visual

<div align="center">

### 🎵 Biblioteca Local y Reproductor con Información en Tiempo Real
![Biblioteca y Reproductor Desktop](docs/screenshots/1_desktop_library_player.svg)

<br/>

### 📡 Conexión Nativa a Servidores Subsonic, Navidrome y Carpetas SMB
![Servidores Subsonic y Navidrome](docs/screenshots/2_subsonic_navidrome_server.svg)

<br/>

### 🎛️ Ecualizador Biquad IIR de 5 Bandas, Reproducción Gapless y ReplayGain
![Ecualizador y Fidelidad de Sonido](docs/screenshots/3_equalizer_fidelity.svg)

<br/>

### 🎨 Personalización Visual Extrema: 7 Temas, Colores Libres y Fondos Propios
![Personalización de Temas y Fondos](docs/screenshots/4_customization_themes.svg)

</div>

---

## 🎮 Novedades de la v2.3.2

* **Discord Rich Presence listo de fábrica**: preconfigurado el Application ID oficial de Boumusic (`1580709355861442592`), solo tienes que activar el interruptor en *Personalización* y tu música aparecerá al instante en Discord.

---

## 🛠️ Novedades de la v2.3.1

* 📊 **Visualizador PCM de rango completo (55 Hz – 13,5 kHz)**: ring-buffer de 1024 muestras con ventana Hann, escala perceptiva en dB, lectura *pre-volumen* (reacciona incluso con volumen bajo) y barra de `28dp` con brillo y puntos *peak-hold* a ~30 FPS.
* 🎮 **Discord Rich Presence corregido**: timestamps en milisegundos (`type: 2` *Listening*), validación real del handshake `READY`/`ERROR`, reconexión automática, actualización al hacer *seek*, estado en vivo y campo para tu **Discord Application ID** en *Personalización* (con acceso directo al portal de Discord para crear tu app *"Boumusic"*).

---

## 🆕 Novedades de la v2.3.0

* ❤️ **Favoritas y Listas Inteligentes**:
  * Botón de **Me gusta (❤️)** en la barra del reproductor y en cada pista de la biblioteca (persistido e incluido en las copias de seguridad JSON).
  * **4 Listas Inteligentes** automáticas: *❤️ Favoritas*, *🆕 Añadidas recientemente*, *🔥 Más escuchadas* y *✨ Nunca escuchadas*.
* 🏷️ **Editor de Metadatos y Carátulas HD**:
  * Nueva opción **"Editar metadatos y carátula"** en el menú de 3 puntitos (`⋮`) de pistas locales con autocompletado online de metadatos y carátula HD, selector local e incrustación sin recodificar (`-c:a copy`).
* 📊 **Visualizador de Audio en Tiempo Real**:
  * Espectro neón reactivo al audio PCM en directo integrado en la barra del reproductor (activable desde *Personalización*).
* 🎮 **Discord Rich Presence**:
  * Integración nativa vía IPC local (Windows Named Pipe y Linux Unix Domain Socket, sin librerías externas) que muestra tu canción y progreso en Discord.
* 📥 **Descargador Pro**:
  * Nuevos toggles para **incrustar carátula HD**, **organizar en subcarpetas de álbum/playlist** (local y SMB/FTP/WebDAV) y **auto-crear playlist** al usar *Descargar todas*.
* 🔀 **Radio Infinita / Auto-play Inteligente**:
  * Al terminar la cola sin repetición activa, añade automáticamente canciones similares de tu biblioteca (por artista, género o álbum).
* 🔄 **Buscador de Actualizaciones Integrado**:
  * Comprobación silenciosa al arrancar y botón manual en *Personalización* conectado directamente a GitHub Releases.

---

## 🆕 Novedades de la v2.2.0

* 🗑️ **Botón "Borrar canción" (Local y Remoto)**:
  * Disponible en el menú de 3 puntitos de la Biblioteca Local y en las pistas de servidores remotos **SMB, FTP y WebDAV** (oculto automáticamente en servidores Subsonic/Navidrome de solo lectura).
  * Incluye diálogo de confirmación, detiene la reproducción activa para liberar el archivo en Windows y limpia cola, historial, caché y listas automáticamente.
* 📥 **Descargador renovado y mucho más fiable**:
  * **Descarga automática de `ffmpeg` estático** en `~/.boumusic/bin` (junto con `yt-dlp`) para convertir automáticamente a **MP3 320 kbps con metadatos ID3v2** reproducibles al instante.
  * **Coincidencia verificada de título y artista** (con normalización Unicode de tildes) para evitar descargar temas equivocados.
  * **Soporte mejorado para pistas sueltas de Spotify** (artista, duración y carátula reales) y **enlaces directos de YouTube / YouTube Music**.
  * **Cola con concurrencia limitada** (máximo 3 descargas simultáneas), directorios temporales aislados por tarea, cancelación real de subprocesos (`destroyForcibly`), estado en vivo y botón de **Reintentar**.
* 🔊 **Reproducción extendida con fallback FFmpeg**:
  * Soporte automático para archivos `.m4a`, `.aac`, `.opus` y `.webm` mediante decodificación PCM con FFmpeg (tanto local con *seek* rápido como en streaming remoto).
* 🛠️ **Estabilidad general**:
  * Subidas SMB sin carpetas duplicadas y cierre seguro de handles; URLs con espacios/acentos correctamente codificadas en WebDAV; persistencia completa de servidores Subsonic en configuración y backups; deduplicación y borrado de canciones en listas; cierre limpio de procesos al salir.

---

## ⚡ Flujo de Conexión y Arquitectura

```mermaid
flowchart LR
    subgraph Fuentes ["1. Fuentes de Música"]
        A["📡 Subsonic / Navidrome / Jellyfin"]
        B["🗄️ Red SMB2/SMB3 (Windows/Linux)"]
        C["☁️ WebDAV / Nextcloud / FTPS"]
        D["💾 Almacenamiento Local (FLAC/MP3/M4A/Opus)"]
    end

    subgraph AudioEngine ["2. Motor de Audio Boumusic"]
        E["🏷️ Extracción ID3v2/Vorbis + Fallback FFmpeg"]
        F["⚡ Reproducción Gapless (0ms)"]
        G["🎚️ Normalización ReplayGain / EBU"]
        H["🎛️ Ecualizador 5 Bandas (Biquad IIR)"]
    end

    subgraph OSIntegration ["3. Sistema Operativo & Salida"]
        I["⌨️ Teclas Multimedia Globales"]
        J["📌 Bandeja del Sistema (Tray)"]
        K["🪟 Barra Nativa Oscura (DWM)"]
        L["🔊 Salida PCM Directa al DAC"]
    end

    Fuentes --> AudioEngine
    AudioEngine --> OSIntegration
```

---

## ⚡ Rendimiento y Eficiencia

A diferencia de los reproductores modernos construidos sobre Electron o navegadores Chromium embebidos (que suelen devorar entre 500 MB y más de 1 GB de memoria RAM con múltiples procesos auxiliares), Boumusic Desktop se apoya directamente en el motor gráfico nativo **Skia (DirectX en Windows / OpenGL y Vulkan en Linux)**:
- **Consumo moderado de memoria**: Estable en ~250 MB de RAM.
- **0% de uso de CPU en reposo**: Sin procesos ocultos de navegador.
- **Interfaz fluida**: Renderizado acelerado por hardware a 60/120 FPS.

---

## 📲 Descarga Directa (v2.3.2)

| Sistema | Paquete | Enlace de Descarga |
| :--- | :--- | :--- |
| **Windows x64** 🪟 | **Instalador Guiado (Setup EXE)** | 👉 **[Descargar Boumusic-2.3.2-Setup.exe](https://github.com/bouet21/Boumusic/releases/download/v2.3.2/Boumusic-2.3.2-Setup.exe)** |
| **Windows x64** 🪟 | **Instalador Windows (MSI)** | 👉 **[Descargar Boumusic-2.3.2.msi](https://github.com/bouet21/Boumusic/releases/download/v2.3.2/Boumusic-2.3.2.msi)** |
| **Windows x64** 🪟 | **Portable (ZIP)** | 👉 **[Descargar Boumusic-Desktop-v2.3.2-windows-x64.zip](https://github.com/bouet21/Boumusic/releases/download/v2.3.2/Boumusic-Desktop-v2.3.2-windows-x64.zip)** |
| **Linux x64** 🐧 | **AppImage Autónomo (Sin requerir Java)** | 👉 **[Descargar Boumusic-2.3.2-x86_64.AppImage](https://github.com/bouet21/Boumusic/releases/download/v2.3.2/Boumusic-2.3.2-x86_64.AppImage)** |
| **Linux x64** 🐧 | **Paquete Portable (Tarball + JRE embebido)** | 👉 **[Descargar Boumusic-2.3.2-linux-x64.tar.gz](https://github.com/bouet21/Boumusic/releases/download/v2.3.2/Boumusic-2.3.2-linux-x64.tar.gz)** |

*(Consulta todas las versiones anteriores en la sección de [Releases de GitHub](https://github.com/bouet21/Boumusic/releases) o revisa el historial detallado en [CHANGELOG.md](CHANGELOG.md)).*

### 🔒 Verificación de Integridad (SHA-256)

Para verificar que tus archivos descargados son auténticos y no han sufrido alteraciones:

```text
57f275c68c461ac1b7877aac68b4285276df4f849807f6c17c81229c9a1b020a  Boumusic-2.3.2-Setup.exe
45afeb48273cd9049aa97af8fb08024a8180fd82a5418ac6d2b76b54abb22bc6  Boumusic-2.3.2.msi
5e180a05ded72464ce3b454e1a0d15bf9ea3fc9a6a68f96c26b0f0be03982ffb  Boumusic-Desktop-v2.3.2-windows-x64.zip
fe59ac93e7e536e08f9e680587144c23690d30581692c6a6f78100c732c7348d  Boumusic-2.3.2-x86_64.AppImage
295e6a0cba51f0c7cf1cb73e746f34bc4fc7a378c4a1b9297c01cd38e514ce83  Boumusic-2.3.2-linux-x64.tar.gz
```

---

## ✨ Características Principales

* 📡 **Soporte Oficial Subsonic / Navidrome / Jellyfin**:
  * Conexión REST API v1.16.1 con autenticación segura token + salt MD5.
  * Navegación por artistas, carpetas de música, álbumes recientes y canciones aleatorias.
  * Streaming continuo y descarga con un clic.
* 🗄️ **Soporte Nativo SMB2/SMB3 (Windows y Linux Samba)**:
  * Conéctate directamente a carpetas compartidas de red local a través del puerto 445 sin necesidad de montar unidades de red manuales.
  * Streaming instantáneo, subida directa desde el descargador y borrado remoto con confirmación.
* ☁️ **Protocolos de Almacenamiento Remoto (FTP / FTPS / WebDAV)**:
  * Accede a tu música alojada en servidores NAS, Nextcloud, ownCloud o servidores FTP seguros con navegación jerárquica por carpetas, subida y borrado remoto.
* ⚡ **Audio de Alta Fidelidad (Gapless, ReplayGain y FFmpeg)**:
  * **Gapless Playback Real**: transición instantánea de 0 milisegundos entre pistas consecutivas manteniendo la línea DAC abierta y pre-cargando el audio.
  * **Normalización ReplayGain / EBU R128**: lectura de etiquetas `REPLAYGAIN_TRACK_GAIN` y ajuste dinámico de volumen con limitador anti-clipping.
  * **Ecualizador de 5 Bandas**: filtros Biquad IIR de estudio paramétricos y refuerzo dinámico de graves (*Bass Boost*).
  * **Soporte ampliado de formatos**: MP3, FLAC, WAV, OGG Vorbis nativos + M4A, AAC, Opus y WebM mediante fallback PCM con FFmpeg.
* ⌨️ **Integración Nativa con el Sistema Operativo**:
  * **Teclas Multimedia Globales**: Reproducir, pausar, siguiente y anterior funcionan en segundo plano desde el teclado en Windows y Linux.
  * **Bandeja del Sistema (System Tray)**: Icono persistente en el área de notificación con tooltip dinámico y menú contextual rápido.
  * **Barra de Título Oscura DWM**: Integración con las APIs de Windows 11/10 (`DwmSetWindowAttribute`) para evitar marcos blancos.
* 🎨 **Personalización Visual Completa**:
  * 7 temas predefinidos (*Cyberpunk*, *Midnight AMOLED*, *Neon Sunset*, *Emerald Matrix*, *Synthwave 80s*, *Solar Amber*, *Rose Gold*).
  * Paleta libre de colores primarios y secundarios, fondos base personalizados e imágenes propias de wallpaper con regulador de atenuación (*dimming*).
* 📥 **Módulo de Búsqueda y Descarga**:
  * Soporta búsqueda por texto (Deezer, iTunes, YouTube), enlaces de **Spotify** (pista, álbum, playlist) y enlaces directos de **YouTube / YouTube Music**.
  * Conversión automática a MP3 320 kbps con metadatos ID3v2 y guardado directo en biblioteca local, SMB, FTP o WebDAV.
* 🗑️ **Gestión Completa de Biblioteca y Listas**:
  * Borrado físico de canciones locales y remotas con confirmación segura, creación/edición de listas y eliminación de pistas de cualquier lista.
* 🔄 **Sincronización Total con Boumusic Android (JSON & M3U8)**:
  * Importa y exporta en un clic copias de seguridad de servidores remotos (incluyendo Subsonic) y listas universales M3U8.
* 🛡️ **Seguridad de Credenciales**:
  * Las contraseñas de servidores remotos se guardan cifradas (AES-GCM de 128 bits), evitando el almacenamiento en texto plano en disco.
* 📦 **Distribución Autónoma para Windows y Linux**:
  * CI automatizado en GitHub Actions que compila y publica instaladores para Windows (`.exe`, `.msi`, `.zip`) y Linux (`.AppImage`, `.tar.gz`) con JRE embebido.

---

## 🚀 Cómo Ejecutar en Desarrollo

Requisitos: **JDK 17 o JDK 21**.

```bash
# Clonar el repositorio
git clone https://github.com/bouet21/Boumusic.git
cd Boumusic

# Ejecutar la aplicación
./gradlew run

# Ejecutar las pruebas unitarias
./gradlew test
```

---

## 📦 Compilación de Instaladores y Paquetes

Boumusic Desktop utiliza el plugin oficial de Compose Desktop con `jpackage`:

* **Instaladores de Windows (`Setup.exe` y `.msi`)**:
  ```powershell
  .\gradlew.bat packageExe packageMsi
  # Genera los instaladores en build/compose/binaries/main/exe/ y build/compose/binaries/main/msi/
  ```
* **Distribución completa autónoma del sistema operativo en curso**:
  ```powershell
  .\gradlew.bat createDistributable
  # Genera la carpeta ejecutable lista en build/compose/binaries/main/app/Boumusic/
  ```
* **Generación de AppImage para Linux (x86_64)**:
  ```bash
  ./scripts/build-linux-appimage.sh
  # Genera Boumusic-2.3.0-x86_64.AppImage
  ```
* **Generación de Tarball portable para Linux**:
  ```bash
  ./scripts/build-linux-tarball.sh
  # Genera Boumusic-2.3.0-linux-x64.tar.gz
  ```

---

## 🗺️ Hoja de Ruta (Roadmap)

- [x] Cliente nativo SMB2/SMB3 para Windows y Linux Samba.
- [x] Soporte oficial para Subsonic / Navidrome / Jellyfin.
- [x] Reproducción Gapless continua sin pausas y normalización ReplayGain.
- [x] Integración con teclas multimedia globales y bandeja del sistema.
- [x] Almacenamiento seguro de credenciales con cifrado AES-GCM.
- [x] Empaquetado automatizado en CI para Windows (EXE/MSI/ZIP) y Linux (AppImage/Tarball).
- [x] Borrado de canciones locales y remotas con confirmación y descarga automática de FFmpeg.
- [x] Favoritas, Listas Inteligentes, Editor de Metadatos/Carátulas HD, Visualizador PCM, Discord Rich Presence, Radio Infinita y Actualizador GitHub.
- [ ] Soporte para macOS (Apple Silicon y x86_64).
- [ ] Control remoto LAN vía WebSocket desde Boumusic Android.

---

## 📄 Licencia

Este proyecto está bajo la Licencia MIT. Consulta el archivo [LICENSE](LICENSE) para más detalles.
