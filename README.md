# Relevo

Mod de Fabric para Minecraft 1.21: un mundo compartido entre amigos, sin pagar un server. Lo abre quien quiera jugar, y si se va, otro sigue con la partida.

- **Relevo de host.** Mientras jugáis, tus amigos van recibiendo una copia del mundo. Cuando el host se va, uno de ellos sigue en unos segundos.
- **Copia en Google Drive.** Al irse el último, el mundo se sube una sola vez, y solo lo que ha cambiado.
- **Si se apaga un PC de golpe**, otro puede seguir desde la última copia.
- **Más mundos dentro del mismo.** `/cr` los crea y `/sv` te lleva. Cada uno tiene su inventario.
- **Sin abrir puertos.** La conexión la da [e4mc](https://e4mc.link), que va dentro del mod.

Descarga el `.jar` en [Releases](../../releases/latest).

Para Minecraft 1.21 con Fabric. Los dos necesitáis el archivo **relevo-0.3.0.jar** y Fabric API en la carpeta de mods. Si tenéis e4mc suelto, quitadlo: ya va dentro.

**Antes de empezar, haz una copia de tu mundo.**

## 1. Preparar Google (solo el dueño, una vez)

Hazlo con la cuenta de Google del mundo. Los nombres están en inglés porque así salen en la página.

> **Novedad de Google, sin probar aún con este mod:** el [modo personal](https://support.google.com/cloud/answer/15544987#personal-mode-onboarding) crea el proyecto y el archivo de **Desktop app** en un paso, y según Google no caduca a los 7 días. Después hay que activar **Google Drive API** en ese proyecto. No sirve para proyectos ya creados.

### Crear el proyecto y activar Drive

1. Entra en [console.cloud.google.com](https://console.cloud.google.com).
2. Arriba a la izquierda, pulsa el nombre del proyecto, luego **New project** y **Create**.
3. Comprueba que arriba está elegido ese proyecto.
4. En el buscador, abre **Google Drive API** y pulsa **Enable**.

### Rellenar los datos

1. Busca **Google Auth Platform** y pulsa **Get started**.
2. En **App name** pon *Relevo*. En **User support email**, tu correo. Pulsa **Next**.
3. En **Audience** marca **External**. *Internal* no sirve: es para empresas.
4. Pon tu correo de contacto, acepta las condiciones si estás de acuerdo y pulsa **Create**.

### Darte permiso

1. En el menú de la izquierda, entra en **Audience**.
2. Baja hasta **Test users** y pulsa **Add users**.
3. Escribe el correo de la cuenta del mundo y pulsa **Save**.

No pulses **Publish app** ni rellenes el Branding. Tiene que seguir poniendo **Testing**.

### Descargar el archivo

1. Entra en **Clients** y pulsa **Create client**.
2. Elige **Desktop app** y pulsa **Create**.
3. Pulsa **Download JSON** antes de cerrar la ventana. Después puede que ya no te deje.

El archivo empieza por **client_secret_**. No se lo pases a nadie.

## 2. Compartir tu mundo (el dueño, una vez)

1. En el menú principal de Minecraft, pulsa **Mundo compartido**.
2. Arrastra el archivo de Google a la ventana, o elígelo con el botón.
3. Pulsa **Conectar con Google** y entra con el correo que añadiste en Test users.
4. Saldrá **Google hasn't verified this app**. Es normal, porque la aplicación la has creado tú. Pulsa **Continue**.
5. Si sale una casilla de Google Drive, márcala. Acepta y espera a que ponga **¡Conectado!**
6. Vuelve a Minecraft y elige tu mundo. La primera subida es la más larga: no apagues el PC.
7. Pulsa **Copiar código de invitación** y pásaselo a tu amigo por privado.

El código es como una contraseña: quien lo tenga puede leer y borrar las copias del mundo.

## 3. Unirse (el amigo, una vez)

1. Copia el código que te han pasado.
2. En Minecraft, pulsa **Mundo compartido** y luego **Pegar un código de invitación**.
3. Pulsa **Unirse a…** si tu amigo está jugando, o **Jugar** si no hay nadie.

El amigo no tiene que entrar en Google.

## 4. Cada 7 días: renovar el acceso

Google corta el acceso a los 7 días de conectar. Entra en **Mundo compartido** antes de poneros a jugar, para ver si toca renovarlo.

1. El dueño entra en **Mundo compartido**. Cuando haya caducado, saldrá **Volver a conectar con Google**: púlsalo y acepta.
2. Luego pulsa **Copiar código de invitación** y le pasa el código nuevo a su amigo.
3. El amigo entra en **Mundo compartido** y pulsa **Pegar un código nuevo**.

Si caduca a mitad de partida, los cambios se quedan en el PC y se suben después de renovar.

## 5. Cada día

- Abre tu mundo en **Un jugador**, como siempre. Si el otro ya está jugando, entras en su partida.
- Si se va quien tiene abierta la partida, el otro sigue. Hay un corte de unos segundos.
- Cuando se va el último, el mundo se sube a Drive una sola vez. Espera a que termine antes de apagar el PC.
- Con **/creativo** vas al mundo creativo y con **/survival** vuelves.

## 6. Más mundos

Cada mundo tiene su propio inventario, vida y experiencia. Nada pasa de uno a otro.

| Comando | Qué hace |
|---|---|
| **/sv** | Enseña la lista de mundos. Haz clic en uno para ir. |
| **/sv nombre** | Te lleva a ese mundo, al sitio donde lo dejaste. |
| **/cr nombre** | Crea un mundo normal, con su propio terreno. |
| **/cr nombre plano** | Crea un mundo plano de hierba. |
| **/cr nombre vacio** | Crea un mundo sin nada, solo con una plataforma de piedra. |

El nombre va sin espacios ni tildes. En los mundos creados se entra en modo creativo.

### Meter un mundo que ya tienes

1. Abre el mundo compartido una vez y ciérralo. Espera a que termine el backup.
2. En **Un jugador**, elige el mundo compartido, pulsa **Editar** y luego **Abrir carpeta del mundo**.
3. Entra en **dimensions** y después en **relevo**.
4. **Copia** ahí la carpeta del otro mundo. Cópiala, no la muevas. El archivo **level.dat** tiene que quedar justo dentro de ella.
5. Abre el mundo compartido y escribe **/sv**.

- El mod le cambia el nombre: "Mi Casa" pasa a ser **mi_casa**.
- Se entra en el modo de juego que tenía ese mundo, con el inventario vacío. Los cofres siguen llenos.
- Solo se ve su mundo normal, sin su Nether ni su End.
- Si no se puede abrir, sale en rojo en **/sv** con el motivo.
- Se sube a Drive con lo demás, así que cuenta para los 15 GB.

### Quitar un mundo

Con el mundo compartido cerrado, borra su carpeta dentro de **dimensions**, **relevo**. Quien estuviera dentro vuelve al survival con lo suyo.

## Si algo falla

| Qué pasa | Qué hace el mod |
|---|---|
| Alt+F4 o crasheo | Una ventana aparte termina el backup si hace falta. |
| Se apaga de golpe el PC de quien tiene la partida | El otro puede seguir desde la última copia, que suele tener unos 5 minutos. Tarda un par de minutos en ofrecerlo. |
| Se apaga el último PC sin subir | Sus cambios siguen en ese PC y se suben al volver a abrir Minecraft. |
| Habéis jugado los dos por separado | Lo que no se pudo subir queda como otro mundo: "nombre (copia fecha)". |
| Queréis volver atrás | **Mundo compartido** y luego **Volver a la copia anterior**, en el PC que hizo el último backup. |
| Se pasan los 5 minutos al conectar con Google | Pulsa **Volver a intentarlo** y conecta otra vez. |

## Conviene saber

- El mundo ocupa más o menos el doble en cada PC, porque el mod guarda su propia copia.
- En Drive solo está la última versión, para no llenar los 15 GB.
- Solo se sube lo que cambia del mapa. Entrar y salir sin hacer nada sube muy poco.
- No abráis el mundo compartido sin el mod: podrías aparecer con el inventario del otro.
- Antes de quitar el mod, usad **/survival**.
- Para unirse hace falta el servicio gratuito de e4mc. Si se cae, uno puede abrir el mundo, pero el otro no podrá entrar.

## Fallos conocidos

- **A veces, al cerrar el mundo, Minecraft 1.21 se queda en "Guardando" para siempre.** Es un fallo del propio Minecraft, que puede salir si se cierra mientras se está generando terreno nuevo. Para evitarlo, espera unos segundos quieto antes de salir. Si pasa, puede perderse lo último que no se había guardado.

## Para quien quiera tocar el código

Hace falta Java 21.

```
./gradlew build
```

Compila el mod en `build/libs` y pasa las pruebas: los mundos con un server de Minecraft, y las copias con dos PCs y un Google Drive simulados.

| Carpeta | Qué hay |
|---|---|
| `relevo/drive` | Copia del mundo en el PC y en Drive, y el programa que termina la subida si se cierra Minecraft |
| `relevo/host` | Lo que manda el host a los demás, y cómo cede la partida |
| `relevo/cliente` | Pantallas, unirse y recibir la copia |
| `Mundos`, `Perfiles` | `/cr`, `/sv` y los inventarios separados |

## Licencia

[MIT](LICENSE). El `.jar` incluye e4mc, que también es MIT. Proyecto de aficionados, sin relación con Mojang, Microsoft, Google ni e4mc.
