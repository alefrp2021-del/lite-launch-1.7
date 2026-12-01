# Lite Launcher (estilo PS3)

Launcher para Android TV y TV box con poca RAM. La interfaz se parece al menú de la PS3 (XMB): las categorías van en una fila horizontal y las apps en una columna vertical, con la ola animada de fondo.

## Controles
| Botón | Acción |
|---|---|
| ◀ ▶ | Cambiar de categoría |
| ▲ ▼ | Recorrer las apps |
| OK | Abrir |
| MENÚ o mantener OK | Opciones: mover de sección, subir o bajar, ocultar, desinstalar |
| ▲ desde la primera app | Ir al **botón de ajustes** (engranaje, arriba a la derecha) |
| AJUSTES del control | Abrir el menú de ajustes directo |
| ATRÁS | Salir del engranaje o volver a la primera app |
| INICIO | Volver al inicio |

## Botón de ajustes (engranaje)
Da acceso rápido a: Ajustes del launcher, Ajustes de Android, Wi-Fi, Pantalla, Sonido, Aplicaciones y Fecha y hora.

## Sonidos
Al moverte, cambiar de categoría, abrir algo o volver, suenan tonos cortos estilo consola. Son originales y se generan dentro de la app. Se apagan desde **Ajustes → Sonidos de navegación**.

## Categorías
- **Ajustes:** fondo de pantalla, tema de color, ola animada, secciones, apps ocultas y ajustes de Android.
- **Entretenimiento, Aplicaciones y Sistema:** las apps se ubican solas en la que corresponde.
- **Las tuyas:** podés crear todas las que quieras desde Ajustes → Secciones, o desde una app con MENÚ → Mover a otra sección → Nueva sección.

## Personalización
- **Tema de color:** "Según el mes" cambia de color cada mes, como la PS3. También hay colores fijos.
- **Fondo de pantalla:** usa cualquier imagen. Copiala a la carpeta *Download* del TV box y elegila desde Ajustes → Fondo de pantalla. Se puede oscurecer para que se lean los textos.
- **Letras:** en *Ajustes → Letras* elegís:
  - **Grosor:** fina, normal, media o negrita.
  - **Contorno o intensidad:** sin contorno, suave, fuerte o máximo. Con *Máximo* se leen sobre cualquier imagen.
  - **Color:** blancas o negras. Con letras negras, el contorno pasa a ser blanco solo, y los íconos de las categorías también cambian de color.
- **Ola animada:** la podés desactivar para que el launcher use todavía menos recursos. También se ve encima de tu imagen de fondo.
- **Calidad gráfica:** en *Automática* detecta si el equipo tiene poca RAM, un procesador débil o una pantalla 4K con poca RAM y pasa a *Liviana*: ola más simple a 20 fps y textos sin sombra. También la podés elegir a mano.

## Por qué es rápido (incluso en TV box de pocos recursos)
- Lee las apps instaladas en segundo plano, así la pantalla aparece al instante y nunca se congela.
- Se adapta solo a pantallas de 720p, 1080p y 4K. En las TVs 4K, los íconos se guardan en calidad 1080p y usan 4 veces menos RAM.
- La ola se dibuja con líneas finas, que la GPU procesa rápido incluso en Android 5, 6 y 7.
- La memoria para íconos se ajusta a la RAM de cada equipo.
- Toda la pantalla la dibuja un solo componente propio, sin listas ni cientos de elementos de Android. Mientras dibuja no crea objetos nuevos, así no se traba por la limpieza de memoria.
- Solo dibuja las apps que están a la vista.
- Los movimientos se animan sincronizados con la pantalla. Cuando todo está quieto no redibuja nada, salvo la ola, que va a 30 cuadros por segundo.
- La ola se pausa cuando abrís otra app, así no gasta nada en segundo plano.
- Los íconos se cargan en segundo plano y ya reducidos al tamaño en pantalla.
- El fondo se guarda en 1280×720 en un formato liviano (unos 1,8 MB de RAM). Se libera al abrir otra app, y si el sistema necesita memoria también libera los íconos.
- No usa librerías externas ni servicios, y el código sale optimizado al compilar.

## ✅ Instalación sin pantalla negra (método recomendado para cualquier TV o TV box)
La pantalla negra al encender aparece cuando se **desactiva el launcher de fábrica**: la TV lo busca al arrancar y no muestra nada. Por eso Lite ya **no necesita que lo desactives**. El de fábrica queda activo y Lite se pone encima apenas aparece: al encender, al apretar INICIO o cuando el sistema intenta volver a mostrarlo.

**Pasos con ADB** (copialos tal cual):
```
adb install -r app-release.apk
adb shell settings put secure enabled_accessibility_services com.lite.launcher/com.lite.launcher.HomeWatcher
adb shell settings put secure accessibility_enabled 1
adb shell cmd package set-home-activity com.lite.launcher/.MainActivity
```
El último comando no existe en Android 4.4 a 6, así que ahí puede dar error: ignoralo.

**Sin PC:** abrí Lite, andá a **Ajustes → Mantener como inicio** y activá *"Lite Launcher: mantener como inicio"* en la pantalla de accesibilidad.

**Si ya habías desactivado el launcher de fábrica**, volvé a activarlo:
```
adb shell pm enable com.google.android.apps.tv.launcherx
adb shell pm enable com.google.android.tvlauncher
```
El que no exista en esa TV va a dar error: ignoralo. Para ver cuáles hay:
```
adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```

Notas:
- El servicio solo detecta qué app pasa a primer plano. No lee la pantalla ni datos.
- El primer comando de accesibilidad reemplaza otros servicios de accesibilidad que estén activos. En TVs y TV box normalmente no hay ninguno.
- En Android 13 o superior, si instalaste el APK desde un explorador de archivos, puede que el interruptor aparezca bloqueado. Usá los comandos ADB, que funcionan siempre.

## Compatibilidad
- Android **4.4 hasta 15**, en TVs y TV box de cualquier marca (TCL, Philips, Sony, Hisense, Xiaomi, Allwinner, Amlogic, Rockchip…).
- Cualquier procesador: ARM, ARM64 o x86. No tiene código nativo.
- Pantallas de 720p, 1080p y 4K.

## Protección contra errores
- Protección extra: si alguna vez el launcher se cerrara 2 veces seguidas por un error, la siguiente vez arranca sin ola, fondo ni sonidos, **solo en esa sesión**. No cambia tu configuración.
- Cada error se guarda en un archivo de registro. Para verlo desde la PC:
  ```
  adb shell cat /sdcard/Android/data/com.lite.launcher/files/errores.txt
  ```
  Si alguna vez aparece algo ahí, mandámelo y lo corrijo.

## Firma fija (necesaria para vender y actualizar)
Si no configurás la firma, GitHub firma cada APK con una clave distinta. Entonces, para actualizar el launcher, primero hay que desinstalar la versión anterior. Con firma fija, las actualizaciones se instalan encima.

1. En tu repositorio de GitHub entrá a **Settings → Secrets and variables → Actions → New repository secret**.
2. Creá los 2 secrets que figuran en el archivo `FIRMA-SECRETA-Lite-Launcher.txt`: **KEYSTORE_PASSWORD** y **KEYSTORE_BASE64**.
3. Compilá de nuevo. En el paso "Preparar firma" del log tiene que decir *Firma fija: SI*.
4. La primera vez que instales la versión con firma fija, desinstalá la anterior. Después ya no hace falta.

**Guardá el archivo de la firma y `lite-release.jks` en un lugar seguro**, por ejemplo un pendrive y tu correo. Si los perdés, no vas a poder actualizar los launchers que ya vendiste.

## Compilar en GitHub
1. Creá un repositorio y subí todo el contenido de esta carpeta, incluida `.github`.
2. En **Actions**, esperá el ✔️ verde. Entrá a esa ejecución y descargá **LiteLauncher-apk** desde **Artifacts**.
3. Instalá `app-release.apk` en el TV box.

Si ya tenías el repositorio, subí los archivos nuevos con **Add file → Upload files**. Antes, borrá la carpeta `app/src/main/res/layout`, porque esta versión ya no la usa.

## Medir cuánta RAM usa
```
adb shell dumpsys meminfo com.lite.launcher | grep -i "TOTAL"
```
