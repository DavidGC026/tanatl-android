# Tanatl para Android y TV

**0.1.0-preview · 22 de diciembre de 2026**

Un explorador local en español para teléfono, tableta, Android TV y Fire TV. El mismo APK elige controles táctiles o navegación con mando y ajusta la distribución al espacio disponible. Usa Kotlin y vistas nativas de Android. El tema carbón, carmín, oro y marfil, la carpeta con doble chevrón y los iconos de tipos de archivo proceden de Tanatl para escritorio, revisión 851ec64. El proyecto de escritorio permanece independiente.

## Primer uso

1. Instala **Tanatl-0.1.0-preview.apk** en Android 8.0 o posterior. Esta edición está optimizada con R8 y lleva una firma de desarrollo. La versión se identifica como `com.dvguzman.tanatl`.
2. Para explorar el almacenamiento compartido elige **Permitir acceso**, activa el acceso de Tanatl en el sistema y vuelve a la aplicación. En algunas TV primero aparece una lista de aplicaciones.
3. Con **Usar espacio local** puedes trabajar en la carpeta privada de la aplicación. Para pasar al almacenamiento compartido después, elige **Inicio → Acceder al dispositivo**. Desinstalar Tanatl o borrar sus datos elimina los archivos de su espacio privado, incluida su papelera.
4. En Inicio, selecciona la tarjeta de almacenamiento, una carpeta de acceso rápido o un archivo reciente. Al abrir un acceso rápido que todavía no existe, Tanatl crea esa carpeta si la unidad lo permite.

| Tarea | Teléfono o tableta | TV |
|---|---|---|
| Desplazarte y abrir | Toca el elemento | Usa las flechas y OK |
| Ver acciones | Mantén pulsado o toca los tres puntos de una fila | Enfoca el elemento y pulsa Menú o mantén OK |
| Ver un nivel anterior | Toca el título de la carpeta y elige una ubicación | Enfoca el título y pulsa OK |
| Volver | Gesto Atrás o flecha superior | Tecla Atrás |
| Leer un PDF | Flechas inferiores para cambiar de página y lupa para ajustar | Izquierda y derecha cambian de página. OK alterna el ajuste |
| Copiar o mover | Elige la acción, abre el destino y toca Pegar aquí | La barra inferior conserva la operación al cambiar de carpeta |
| Recuperar un elemento | Papelera → elemento → Restaurar | Mismo recorrido con el mando |

**Archivos con el mismo nombre.** Tanatl ofrece conservar ambos con un número, elegir otro destino u omitir las coincidencias. Los elementos ya completados de un lote se conservan al cancelar. La papelera se guarda en la propia unidad, sin vencimiento automático. No libera espacio hasta eliminar definitivamente los elementos. Si la carpeta original desapareció, vuelve a crearla antes de restaurar.

**Alcance.** La aplicación funciona sin permiso de Internet. Trabaja con las unidades que Android expone y respeta las carpetas restringidas por el sistema. La importación necesita un selector de documentos del dispositivo. El audio y video dependen de los códecs de Android. Para otros formatos usa **Abrir con…**. No hay cliente SMB, SFTP ni sincronización de nube integrada en esta versión.

## Compilar y comprobar

Abre la carpeta raíz en Android Studio o usa el wrapper incluido con JDK 21, Android SDK 37 y la variable `ANDROID_HOME` configurada.

```sh
./gradlew :app:testDebugUnitTest :app:lintPreview :app:assemblePreview
```

El APK resultante está en `app/build/outputs/apk/preview/app-preview.apk`. Para actualizar una instalación se requiere la misma firma. No empaquetes almacenes de claves, perfiles, datos locales o rutas personales. La variante release queda disponible para definir otra firma de distribución fuera del repositorio.

## Mapa de bloques

Las rutas de Kotlin son relativas a `app/src/main/java/com/dvguzman/tanatl/`.

| Bloque | Dónde se edita | Datos y dependencias | Reutilización y límites |
|---|---|---|---|
| Lanzador y permisos | `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `Storage.kt` | Android, permisos por versión, StorageManager y MediaStore | Reutiliza el descubrimiento y la recuperación tras Ajustes. Adapta identificador, autoridad de archivos y permisos a cada aplicación. |
| Apariencia e inicio | `Design.kt`, `Screens.kt`, `design/`, `app/src/main/res/values/styles.xml` | Recursos DVG, ancho, tamaño de fuente y tipo de equipo | Conserva la geometría y el foco. Sustituye marca, paleta y recursos en otros proyectos. |
| Exploración | `MainActivity.kt`, `Browser.kt`, `Library.kt` | Historial de rutas, RecyclerView, búsqueda y caché de miniaturas | Se pueden reutilizar búsqueda por nombre sin acentos, orden y lista. Las raíces y la visibilidad dependen del sistema. |
| Vista previa | `Inspector.kt`, `Preview.kt` | PdfRenderer, BitmapFactory, ExifInterface, VideoView | El panel lateral de TV sigue el foco. El visor grande es independiente. Cambiar los tamaños de rasterizado afecta la memoria. |
| Acciones y lotes | `Menus.kt`, `Actions.kt`, `Batch.kt`, `FileOps.kt` | Selección, portapapeles interno, ejecutor fuera del hilo de interfaz, Java NIO | Reutiliza validación y pruebas junto con la lógica de conflictos. Mantén la comprobación del origen y la política de no reemplazar. |
| Papelera y preferencias | `Library.kt`, `MainActivity.kt`, `Actions.kt` | Carpeta oculta `.tanatl-papelera` por unidad, rutas relativas y preferencias privadas | Conserva el control de rutas y el consentimiento para eliminar. Excluye del traslado el contenido y los marcadores del usuario. |
| Importar y compartir | `Storage.kt`, `Preview.kt` | Selector del sistema, ShareProvider sin exportar, permisos temporales de lectura | Si cambia el paquete, actualiza la autoridad en código y manifiesto. No amplíes los permisos a toda la raíz al compartir. |

### Fuentes y archivos generados

Los SVG de `design/icons/` y `design/banner.svg` son las fuentes de los recursos de identidad. El script `scripts/icons.sh` regenera los PNG de `app/src/main/res/drawable-nodpi/` con librsvg y Noto Sans. Los iconos de las acciones están en `Glyph` en `Design.kt`. Conserva la licencia en `app/src/main/assets/Tanatl-MIT.txt`. Las carpetas de compilación, QA y entrega quedan fuera del código distribuible.

## Validación y límites

| Prueba | Resultado esperado |
|---|---|
| `FileOpsTest`, `LibraryTest`, `BatchTest` y `SelectionTest` en `app/src/test/` | Pasan las pruebas de nombres, enlaces, cambios del origen, conflictos, restauración y lotes con archivos temporales. |
| Crear una carpeta de prueba, renombrarla, enviarla a la papelera y restaurarla | La carpeta vuelve a su ubicación. Si el nombre está ocupado se conserva lo que había allí. |
| Buscar “musica” en una carpeta con “Música.txt” | Aparece la coincidencia sin cambiar el nombre almacenado. |
| TV con archivos sintéticos y teléfono de prueba | El foco llega a las acciones, las vistas se adaptan a la orientación y el PDF permite avanzar y retroceder. |

Inicio enseña hasta seis recientes. **Ver todos** presenta hasta cuarenta candidatos recientes a partir de MediaStore y un sondeo limitado de las carpetas rápidas. La búsqueda recursiva se acota a 2 000 coincidencias y el visor de texto a 131 072 caracteres. La búsqueda desde una carpeta se limita a esa rama. Las carpetas se muestran primero al ordenar.

Mantén la app en primer plano en transferencias largas. Una terminación forzada puede dejar temporales en destino y no hay reanudación automática. Las pruebas con carpetas temporales simulan volúmenes distintos. Sigue pendiente comprobar una unidad USB o SD física, incluida su desconexión durante una transferencia. No hay publicación en tiendas.
