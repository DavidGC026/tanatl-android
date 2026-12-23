# Tanatl para Android y TV

[**0.2.1-preview**](https://github.com/DavidGC026/tanatl-android/releases/tag/v0.2.1-preview) · 22 de diciembre de 2026 · [Inicio](README.md) · [Capturas](docs/capturas/README.md)

Un explorador de archivos locales y de red en español para teléfono, tableta, Android TV y Fire TV. El mismo APK elige controles táctiles o navegación con mando y ajusta la distribución al espacio disponible. Usa Kotlin y vistas nativas de Android. El tema carbón, carmín, oro y marfil, la carpeta con doble chevrón y los iconos de tipos de archivo proceden de Tanatl para escritorio, revisión 851ec64. El proyecto de escritorio permanece independiente.

## Primer uso

1. Instala [**Tanatl-0.2.1-preview.apk**](https://github.com/DavidGC026/tanatl-android/releases/download/v0.2.1-preview/Tanatl-0.2.1-preview.apk) en Android 8.0 o posterior. Para conservar los datos, actualiza sobre la instalación anterior. Esta edición está optimizada con R8 y lleva una firma de desarrollo. La versión se identifica como `com.dvguzman.tanatl`.
2. Para explorar el almacenamiento compartido elige **Permitir acceso**, activa el acceso de Tanatl en el sistema y vuelve a la aplicación. En algunas TV primero aparece una lista de aplicaciones.
3. Con **Usar espacio local y red** puedes trabajar en la carpeta privada de la aplicación. Para pasar al almacenamiento compartido después, elige **Inicio → Acceder al dispositivo**. Desinstalar Tanatl o borrar sus datos elimina los archivos de su espacio privado, incluida su papelera.
4. En Inicio, selecciona la tarjeta de almacenamiento, una carpeta de acceso rápido o un archivo reciente. Al abrir un acceso rápido que todavía no existe, Tanatl crea esa carpeta si la unidad lo permite.

| Tarea | Teléfono o tableta | TV |
|---|---|---|
| Desplazarte y abrir | Toca el elemento | Usa las flechas y OK |
| Ver acciones | Mantén pulsado o toca los tres puntos de una fila | Enfoca el elemento y pulsa Menú o mantén OK |
| Ver un nivel anterior | Toca el título de la carpeta y elige una ubicación | Enfoca el título y pulsa OK |
| Ver archivos y carpetas ocultos | Toca **Ver 3 ocultos** junto al recuento | Sube desde el primer elemento hasta el botón de ocultos y pulsa OK |
| Volver | Gesto Atrás o flecha superior | Tecla Atrás |
| Leer un PDF | Flechas inferiores para cambiar de página y lupa para ajustar | Izquierda y derecha cambian de página. OK alterna el ajuste |
| Copiar o mover | Elige la acción, abre el destino y toca Pegar aquí | La barra inferior conserva la operación al cambiar de carpeta |
| Recuperar un elemento | Papelera → elemento → Restaurar | Mismo recorrido con el mando |

**Archivos con el mismo nombre.** Tanatl ofrece conservar ambos con un número, elegir otro destino u omitir las coincidencias. Los elementos ya completados de un lote se conservan al cancelar. La papelera se guarda en la propia unidad, sin vencimiento automático. No libera espacio hasta eliminar definitivamente los elementos. Si la carpeta original desapareció, vuelve a crearla antes de restaurar.

## Archivos y carpetas ocultos

Abre una carpeta local o de red. Si contiene elementos ocultos, verás un botón como **Ver 3 ocultos**. El número depende de la carpeta y, si filtraste por nombre en el servidor, cuenta solo las coincidencias. Si todos los elementos están ocultos, el botón **Mostrar archivos ocultos** aparece en el centro.

Pulsa el botón para mostrarlos. La descripción en dorado identifica cada elemento oculto. Puedes abrir una carpeta como `.config` o leer archivos como `.gitignore` y `.bashrc` en el visor de texto. En la TV, el panel lateral evita mostrar el contenido de un archivo de texto oculto al pasar el foco. Ábrelo con **OK** para leerlo. Pulsa **Ocultar de nuevo** para volver a la vista habitual.

También puedes usar **⋮ → Mostrar archivos ocultos** en el menú superior, cambiar la opción en **Ajustes** o pulsar **Ctrl + H** dentro de una carpeta. Cada equipo recuerda su elección para todas sus carpetas, las búsquedas y las unidades que hayas habilitado en el selector de Android. La opción viene desactivada en instalaciones nuevas.

Tanatl reconoce los nombres que empiezan con punto en el dispositivo y en Nextcloud, WebDAV, SMB y SSH/SFTP. En SMB también reconoce el atributo de oculto aunque el nombre empiece por una letra. Solo aparecen las entradas que el servidor permite listar. La papelera interna de Tanatl se consulta siempre desde **Papelera**.

## Red y nube

Para empezar sin dar acceso a todos los archivos del dispositivo, elige **Usar espacio local y red**. Abre **Red** en el móvil o **Red y nube** en la TV. Al usar una conexión local, acepta el [permiso de red local de Android 17](https://developer.android.com/privacy-and-security/local-network-permission) si aparece. También se puede solicitar desde **⋮ → Permitir red local**. Solo se conecta a los servicios que elijas.

| Servicio | Qué escribir | Cómo iniciar sesión |
|---|---|---|
| Nextcloud | La dirección principal de tu instalación, por ejemplo `https://nube.ejemplo.com/` o `https://ejemplo.com/nube/` | **Vincular Nextcloud** genera un QR con [Login Flow v2](https://docs.nextcloud.com/server/latest/developer_manual/client_apis/LoginFlow/index.html#login-flow-v2). Escanéalo desde el móvil o pulsa **Abrir en navegador** y autoriza el acceso. También puedes usar una contraseña de aplicación. |
| WebDAV | La URL HTTPS directa de la carpeta, por ejemplo `https://servidor.ejemplo.com/dav/` | Usuario y contraseña con autenticación básica, o ambos campos vacíos para una carpeta pública. En Nextcloud se puede usar la [ruta WebDAV del usuario](https://docs.nextcloud.com/server/latest/developer_manual/client_apis/WebDAV/basic.html). |
| Carpeta SMB | `smb://192.168.1.20/Viajes/Multimedia` o `\\equipo\Viajes`. Se necesita el nombre del recurso compartido. | Usuario o `DOMINIO\usuario` y contraseña del PC o NAS. SMB 2 o 3 con firma y puerto 445 predeterminado. Se excluyen SMB1, invitado y DFS. Usa una red de confianza. |
| SSH / SFTP | `sftp://192.168.1.20/srv/peliculas`. También acepta `ssh://` y `sshfs://`. Sin ruta abre la carpeta personal y con `/` abre la raíz del servidor. | Usuario y contraseña por separado. Usa el puerto 22 salvo que indiques otro. En la primera conexión compara la huella SHA-256 con la del servidor por un canal de confianza. Si cambia, Tanatl bloquea la conexión. Esta edición requiere acceso SFTP con contraseña. |

Usa en Nextcloud y WebDAV la dirección HTTPS final con un certificado válido para el dispositivo. Tanatl rechaza certificados desconocidos y redirecciones HTTP. El acceso es bajo demanda, sin sincronización automática.

### Compartir servidor con…

1. Instala esta versión en los dos equipos. Conecta ambos a la misma red local por Wi‑Fi o Ethernet. Comprueba que la dirección del servidor también sea accesible desde el destino.
2. En la TV abre **Red y nube → Recibir servidor**. Aparecerán el nombre, la IP privada con puerto y un código de cuatro grupos. La invitación sirve una sola vez, dura dos minutos y se cancela al cerrar la pantalla o dejar la aplicación en segundo plano.
3. En el móvil abre **Red → ⋮** junto al servidor y pulsa **Compartir servidor con…**. Para iniciar en una subcarpeta, abre el menú de esa carpeta y elige la misma acción. Selecciona el nombre de la TV detectada por [Android NSD](https://developer.android.com/develop/connectivity/wifi/use-nsd) o escribe la **IP y el puerto de la invitación**. Si la red aísla a sus clientes, los dos dispositivos necesitan una red donde puedan comunicarse entre sí.
4. **Compara los cuatro grupos** en ambas pantallas. Si difieren, cancela. Para evitar escribir en la TV, activa **Incluir contraseña** únicamente en un dispositivo de confianza. Pulsa **Coincide · Enviar**.
5. En la TV revisa el servidor recibido. Si reconoces al remitente y al servidor, elige **Conectar solo esta vez** o **Conectar y guardar**. Sin contraseña se muestra **Revisar y conectar**, para terminar la autenticación en el destino. También funciona de TV a móvil. En el mando, abre el menú con Menú o manteniendo OK.

**Qué se comparte.** El envío transmite un solo perfil por un canal TLS temporal. Incluye el tipo, el nombre, la dirección, el usuario, la ruta inicial y, en SSH, la huella. La contraseña o el acceso de aplicación de Nextcloud se omiten de forma predeterminada. La TV abre su propia conexión con el servidor. El móvil puede desconectarse después. Los archivos, las demás cuentas y los permisos del selector permanecen en el dispositivo de origen.

**La carpeta inicial no limita los permisos de la cuenta.** Si compartes una contraseña, el destino puede tener acceso a otras carpetas de esa cuenta. Para una TV compartida, crea en el servidor una cuenta de solo lectura limitada a las carpetas que quieras mostrar.

### Montar una ruta y trabajar con los archivos

- En la carpeta de red, mantén OK o abre **⋮ → Montar en Tanatl**. Dale un nombre. Aparecerá en **Mis conexiones** como una unidad independiente. El menú superior también ofrece **Montar esta carpeta en Tanatl** dentro de una subcarpeta.
- Las rutas de [SSHFS](https://github.com/libfuse/sshfs#about) se abren por SFTP dentro de Tanatl, sin root ni montaje FUSE global. En el móvil, **⋮ → Mostrar en el selector de Android** permite abrir archivos de una unidad guardada desde otras apps en modo de solo lectura mediante el [selector del sistema](https://developer.android.com/guide/topics/providers/create-document-provider). **Quitar del selector de Android** invalida los accesos anteriores.
- Usa el filtro por nombre de la carpeta actual y cambia entre lista y mosaico. Para imágenes, texto y PDF, Tanatl crea una copia temporal de hasta 96 MiB. El audio y el video se leen por tramos cuando se conoce el tamaño y el servidor admite la lectura por posición. Los códecs dependen del dispositivo.
- Elige **Guardar en Descargas** para copiar a la carpeta de descargas del espacio activo. Si usas el espacio privado, esa copia permanece dentro de Tanatl. Para escoger el destino, usa **Copiar al dispositivo… → Guardar aquí**.
- En **Archivos** selecciona uno o varios elementos, pulsa **Subir a la red**, abre la carpeta de destino y elige **Subir aquí**. Revisa el destino antes de confirmar. También puedes crear carpetas. Las transferencias de red conservan los originales y se detienen si hay un conflicto de nombre. Esta edición no ofrece mover ni borrar archivos del servidor.
- Con **Recordar en este dispositivo**, Tanatl cifra el perfil mediante AES-GCM con una clave de [Android Keystore](https://developer.android.com/privacy-and-security/keystore). Si desactivas la opción, el acceso queda en memoria durante la sesión. **Cerrar sesión** retira un acceso temporal. **Olvidar conexión** retira un perfil guardado de ese equipo. Retira por separado cada unidad montada y las copias enviadas. Para revocar la autorización de Nextcloud, usa también **Seguridad** en tu cuenta.

## Compilar y comprobar

Abre la carpeta raíz en Android Studio o usa el wrapper incluido con JDK 21, Android SDK 37 y la variable `ANDROID_HOME` configurada.

```sh
./gradlew :app:testDebugUnitTest :app:lintPreview :app:assemblePreview
```

El APK resultante está en `app/build/outputs/apk/preview/app-preview.apk`. Para actualizar una instalación se requiere la misma firma. No empaquetes almacenes de claves, perfiles, datos locales o rutas personales. La variante release queda disponible para definir otra firma de distribución fuera del repositorio.

La [versión preliminar](https://github.com/DavidGC026/tanatl-android/releases/tag/v0.2.1-preview) incluye el APK y su archivo `SHA256SUMS`. Descarga ambos en una carpeta y comprueba el APK con `sha256sum -c SHA256SUMS`.

## Mapa de bloques

Las rutas de Kotlin son relativas a `app/src/main/java/com/dvguzman/tanatl/`.

| Bloque | Dónde se edita | Datos y dependencias | Reutilización y límites |
|---|---|---|---|
| Lanzador y permisos | `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `Storage.kt` | Android, permisos por versión, StorageManager y MediaStore | Reutiliza el descubrimiento y la recuperación tras Ajustes. Adapta identificador, autoridad de archivos y permisos a cada aplicación. |
| Apariencia e inicio | `Design.kt`, `Screens.kt`, `design/`, `app/src/main/res/values/styles.xml` | Recursos DVG, ancho, tamaño de fuente y tipo de equipo | Conserva la geometría y el foco. Sustituye marca, paleta y recursos en otros proyectos. |
| Exploración | `MainActivity.kt`, `Browser.kt`, `Library.kt` | Historial de rutas, RecyclerView, búsqueda y caché de miniaturas | Se pueden reutilizar búsqueda por nombre sin acentos, orden y lista. Las raíces y la visibilidad dependen del sistema. |
| Archivos ocultos | `HiddenFiles.kt`, `Library.kt`, `MainActivity.kt`, `Network.kt`, `SmbDrive.kt`, `Browser.kt`, `NetworkScreens.kt` | Preferencia `hidden`, nombres con punto y atributo SMB. `FolderContents` agrupa la lista ordenada y su vista sin ocultos. | Reutiliza el listado en memoria al cambiar la visibilidad. Conserva el filtro, el foco y las exclusiones de rutas. La búsqueda recursiva se vuelve a ejecutar porque cambia el conjunto de carpetas visitadas. |
| Vista previa | `Inspector.kt`, `Preview.kt` | PdfRenderer, BitmapFactory, ExifInterface, VideoView | El panel lateral de TV sigue el foco. El visor grande es independiente. Cambiar los tamaños de rasterizado afecta la memoria. |
| Acciones y lotes | `Menus.kt`, `Actions.kt`, `Batch.kt`, `FileOps.kt` | Selección, portapapeles interno, ejecutor fuera del hilo de interfaz, Java NIO | Reutiliza validación y pruebas junto con la lógica de conflictos. Mantén la comprobación del origen y la política de no reemplazar. |
| Papelera y preferencias | `Library.kt`, `MainActivity.kt`, `Actions.kt` | Carpeta oculta `.tanatl-papelera` por unidad, rutas relativas y preferencias privadas | Conserva el control de rutas y el consentimiento para eliminar. Excluye del traslado el contenido y los marcadores del usuario. |
| Importar y compartir | `Storage.kt`, `Preview.kt` | Selector del sistema, ShareProvider sin exportar, permisos temporales de lectura | Si cambia el paquete, actualiza la autoridad en código y manifiesto. No amplíes los permisos a toda la raíz al compartir. |
| Navegación de red | `Network.kt`, `NetworkScreens.kt`, `NetworkActions.kt` | `NetworkDrive`, rutas validadas por segmentos, perfiles y foco del mando | Reutiliza el contrato de unidades y la ordenación. Adapta los menús al tamaño y al tipo de entrada. `MountedDrive` cambia la carpeta inicial, sin alterar los permisos del servidor. |
| Alta y conexión | `ConnectionSetup.kt`, `Accounts.kt`, `app/src/main/res/values/network.xml` | Diálogo táctil o de mando, permisos de red, preferencias privadas, Keystore | Conserva el cifrado y la sesión opcional. Adapta los alias de las claves y excluye perfiles, contraseñas y autorizaciones del código distribuido. |
| Nube | `Nextcloud.kt`, `DavDrive.kt`, `DavListing.kt` | OkHttp, ZXing, HTTPS, autenticación de Nextcloud, WebDAV | Reutiliza la lectura acotada y la comprobación de origen. Ajusta las URL del proveedor. Las subidas usan PUT temporal y MOVE sin reemplazo. |
| PC o NAS | `SmbDrive.kt`, `app/proguard-rules.pro` | [SMBJ](https://github.com/hierynomus/smbj), NTLM, SMB firmado y eventos MBassador | Reutiliza con sus reglas R8. Prueba también el APK optimizado. Conserva el rechazo de enlaces y redirecciones. |
| Rutas SSH | `SshConnection.kt`, `SftpDrive.kt` | [SSHJ](https://github.com/hierynomus/sshj), SFTP y verificación de la clave de host | Reutiliza el control de huella y las lecturas por posición. No traslades las huellas ni las cuentas de una instalación a otra. |
| Envío local entre equipos | `ShareScreens.kt`, `LocalDiscovery.kt`, `ServerShare.kt` | DNS-SD, IPv4 privada, certificados efímeros de OkHttp TLS y dos confirmaciones | Mantén la comparación visual, el límite de tiempo y la selección explícita de la contraseña. El tipo de servicio y la versión del perfil tienen que coincidir entre equipos. |
| Transferencia y reproducción | `NetworkTransfers.kt`, `NetworkStreams.kt`, `Preview.kt` | Java NIO, `SeekReader`, descriptores de Android y caché privada | Conserva la validación de nombres y tamaño y la cancelación. Prueba las lecturas por posición con cada servidor. |
| Selector de Android | `RemoteDocuments.kt`, `DocumentRoute.kt`, `AndroidManifest.xml` en `app/src/main/` | `DocumentsProvider`, identificadores revocables y `MANAGE_DOCUMENTS` | Solo para perfiles habilitados por la persona. Adapta la autoridad al paquete y conserva el modo de lectura. |

### Fuentes y archivos generados

Los SVG de `design/icons/` y `design/banner.svg` son las fuentes de los recursos de identidad. El script `scripts/icons.sh` regenera los PNG de `app/src/main/res/drawable-nodpi/` con librsvg y Noto Sans. Los iconos de las acciones están en `Glyph` en `Design.kt`. Conserva la licencia en `app/src/main/assets/Tanatl-MIT.txt`. Las carpetas de compilación, QA y entrega quedan fuera del código distribuible.

## Validación y límites

| Prueba | Resultado esperado |
|---|---|
| `FileOpsTest`, `LibraryTest`, `BatchTest` y `SelectionTest` en `app/src/test/` | Pasan las pruebas de nombres, enlaces, cambios del origen, conflictos, restauración y lotes con archivos temporales. |
| Crear una carpeta de prueba, renombrarla, enviarla a la papelera y restaurarla | La carpeta vuelve a su ubicación. Si el nombre está ocupado se conserva lo que había allí. |
| Buscar “musica” en una carpeta con “Música.txt” | Aparece la coincidencia sin cambiar el nombre almacenado. |
| TV con archivos sintéticos y teléfono de prueba | El foco llega a las acciones, las vistas se adaptan a la orientación y el PDF permite avanzar y retroceder. |
| `NetworkTest`, `DavDriveTest` y `NetworkTransferTest` | Comprueban rutas, enlaces, XML, autenticación, lecturas por posición, conflictos y cancelaciones. |
| `HiddenFilesTest` y `DavDriveTest` | Comprueban el recuento y la búsqueda, el atributo SMB, las rutas con punto y las respuestas WebDAV de prueba con nombres codificados. |
| Mostrar y volver a ocultar en una carpeta con `.config` y `.gitignore` | Cambia el recuento sin volver a pedir la carpeta al servidor. Se puede entrar en `.config` y leer `.gitignore`. Si el filtro solo encuentra ocultos aparece una acción para verlos. |
| `ServerShareTest` y `DocumentRouteTest` | Comprueban la transmisión local con y sin contraseña, la cancelación, los límites de entrada y los permisos entre rutas. |
| TV en **Recibir servidor** y teléfono en **Compartir servidor con…** | La TV aparece por nombre. Es posible introducir IP y puerto. Los cuatro grupos coinciden. El destino puede rechazar la conexión antes de usarla. |
| Montar una subcarpeta y volver a abrirla | La unidad empieza en esa carpeta. Si se guardó, sigue disponible al reiniciar la aplicación. |

En la **0.2.1** pasaron las 91 pruebas del proyecto y dos adicionales contra servidores temporales de OpenSSH y Samba. La [galería de esta versión](docs/capturas/README.md) muestra el APK optimizado en un móvil Android 17 emulado con SFTP y en un Android TV 16 emulado con SMB. El archivo adicional de la TV, `Marcado.txt`, tiene el atributo de oculto. También se comprobó el almacenamiento local, el filtro, el mando, el atajo de teclado y la letra ampliada. En el Xiaomi y la Fire TV se actualizó la 0.2.0 a la 0.2.1 sin desinstalar. Se verificaron ambos lanzadores y el SHA-256 del APK instalado en cada equipo. Las pruebas de navegación usaron archivos de laboratorio.

La entrega **0.2.0** se probó en emuladores de Android TV 16 y móvil Android 17 con una red Wi‑Fi virtual compartida. El teléfono encontró la TV por nombre, envió un acceso SMB y la TV abrió el contenido. También se envió una subcarpeta por IP sin contraseña. Se probaron la sesión temporal, el guardado, el selector de documentos, su revocación, PDF y video. En los ejemplos de laboratorio, `127.0.0.1` corresponde al acceso desde el emulador. Usa la IP real de tu servidor.

Las 83 pruebas de la 0.2.0 se complementaron con cuatro pruebas en servidores desechables de Samba, SSH y Nextcloud 32, incluido su acceso por WebDAV. Para completar la autorización de Nextcloud en el navegador se usó una compilación de ensayo que confiaba en el certificado local del laboratorio. El APK entregado rechazó ese certificado. Las cuentas de prueba, la configuración de confianza del laboratorio y sus servidores se excluyen de la distribución.

En un Xiaomi con Android 17 y una Fire TV AFTKM con Fire OS basado en API 30 se actualizó la 0.1 a la 0.2 sin desinstalar y se cotejó el SHA-256 de ambos APK instalados. En la Fire TV se comprobaron la navegación con el mando y la creación y cancelación de la invitación sin iniciar sesión. El envío de perfiles y la navegación de archivos de muestra se probaron entre emuladores.

Inicio enseña hasta seis recientes. **Ver todos** presenta hasta cuarenta candidatos recientes a partir de MediaStore y un sondeo limitado de las carpetas rápidas. En los archivos locales, la búsqueda recursiva se acota a 2 000 coincidencias y el visor de texto a 131 072 caracteres. La búsqueda desde una carpeta se limita a esa rama. Las carpetas se muestran primero al ordenar.

Las copias por red admiten hasta 20 000 elementos y 64 niveles de subcarpetas. Mantén la app en primer plano en transferencias largas. Una terminación forzada puede dejar temporales en destino y no hay reanudación automática. Las pruebas con carpetas temporales simulan volúmenes distintos. Sigue pendiente comprobar una unidad USB o SD física, incluida su desconexión durante una transferencia. No hay publicación en tiendas.
