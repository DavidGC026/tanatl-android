<p align="center">
  <img src="design/icons/app-mark.svg" width="76" alt="">
</p>

<h1 align="center">Tanatl para Android y TV</h1>

<p align="center">
  Un explorador de archivos en español para teléfono, tableta, Android TV y Fire TV.<br>
  Un mismo APK se adapta a la pantalla táctil y al mando.
</p>

<p align="center">
  <a href="https://github.com/DavidGC026/tanatl-android/releases/download/v0.2.1-preview/Tanatl-0.2.1-preview.apk"><strong>Descargar APK 0.2.1-preview</strong></a> ·
  <a href="https://github.com/DavidGC026/tanatl-android/releases/tag/v0.2.1-preview">Notas de la versión</a> ·
  <a href="LEEME.md">Guía de uso y desarrollo</a>
</p>

<p align="center">
  <a href="docs/capturas/TV-mostrar.png"><img src="docs/capturas/TV-mostrar.png" width="77%" alt="Tanatl en Android TV con la carpeta .config seleccionada en una unidad SMB"></a>
  <a href="docs/capturas/Movil-mostrar.png"><img src="docs/capturas/Movil-mostrar.png" width="19.5%" alt="Tanatl en un teléfono con la misma carpeta y archivos ocultos sobre SFTP"></a>
</p>

Tanatl reúne los archivos del dispositivo, las carpetas de un PC o NAS y los servidores de la nube. Puedes configurar una conexión en el teléfono y enviarla a la TV por la red local para evitar escribir la dirección con el mando.

## Primeros pasos

1. Instala el [APK de prueba](https://github.com/DavidGC026/tanatl-android/releases/download/v0.2.1-preview/Tanatl-0.2.1-preview.apk) en Android 8.0 o posterior. Esta versión lleva una firma de desarrollo. Si ya tienes una versión anterior con la misma firma, actualiza sin desinstalar para conservar tus datos.
2. Elige **Permitir acceso** para explorar el almacenamiento compartido o **Usar espacio local y red** para trabajar en el espacio privado de Tanatl y en tus servidores.
3. Abre **Archivos** o entra en **Red y nube**. Puedes conectar Nextcloud, WebDAV por HTTPS, carpetas SMB 2/3 y servidores SSH mediante SFTP.

Para comprobar la descarga, guarda el APK y [SHA256SUMS](https://github.com/DavidGC026/tanatl-android/releases/download/v0.2.1-preview/SHA256SUMS) en la misma carpeta y ejecuta `sha256sum -c SHA256SUMS`.

## De tu teléfono a la TV

1. Conecta ambos equipos a la misma red. En la TV abre **Red y nube → Recibir servidor**.
2. En el teléfono abre **Red**, toca **⋮** junto al servidor y elige **Compartir servidor con…**. Selecciona la TV por nombre o introduce la IP y el puerto que aparecen en la invitación.
3. Compara los cuatro grupos del código en ambas pantallas. Si coinciden, envía el perfil y revísalo en la TV antes de aceptarlo.

La contraseña se omite por defecto. Si decides incluirla, la TV tendrá los permisos de esa cuenta. La TV se conecta directamente al servidor y el teléfono puede desconectarse después.

## Explorar archivos

| Tarea | Cómo hacerlo |
| --- | --- |
| Ver archivos ocultos | Pulsa **Ver 3 ocultos** junto al recuento o **⋮ → Mostrar archivos ocultos**. También funciona **Ctrl + H**. Tanatl reconoce los nombres con punto y el atributo de oculto de SMB. |
| Guardar una ruta | Abre el menú de una carpeta remota y elige **Montar en Tanatl**. Las direcciones `sshfs://` se abren por SFTP dentro de la aplicación. |
| Consultar y transferir | Abre imágenes, texto, PDF, audio y video. Puedes copiar al dispositivo y subir archivos. La versión actual conserva los originales y no permite borrar ni mover archivos del servidor. |
| Usar el mando | Desplázate con las flechas, abre con **OK** y mantén **OK** o pulsa **Menú** para ver las acciones de un elemento. |

[Ver las capturas de móvil y TV](docs/capturas/README.md) · [Consultar los permisos y límites](LEEME.md)

## Compilar

Se requieren JDK 21 y Android SDK 37. Define `ANDROID_HOME` y usa el wrapper incluido desde la raíz del proyecto.

```sh
./gradlew :app:testDebugUnitTest :app:lintPreview :app:assemblePreview
```

El APK queda en `app/build/outputs/apk/preview/app-preview.apk`. Una compilación local usa la firma de desarrollo de tu equipo. Para actualizar una instalación se necesita la firma con la que se instaló.

Consulta el [mapa de bloques](LEEME.md#mapa-de-bloques) y las [pruebas de la versión](LEEME.md#validación-y-límites). La aplicación usa Kotlin y vistas nativas. El diseño y los iconos proceden de [Tanatl para Linux](https://github.com/DavidGC026/tanatl). La [licencia de los recursos originales](app/src/main/assets/Tanatl-MIT.txt) se incluye en la aplicación.
