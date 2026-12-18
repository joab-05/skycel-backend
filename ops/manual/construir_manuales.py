import re
# Genera los dos manuales (JSystem y web) a partir de capítulos comunes y variantes.
# Reglas del lector: nada de viñetas con sangría; cada paso en una sola línea; los títulos «## » no se renombran (F1 los usa).
import io

RUTA_JS = r"C:\Users\PC\IdeaProjects\JSystem\src\main\resources\ayuda\manual.md"
RUTA_WEB = r"C:\Users\PC\Documents\skycel-backend\src\main\resources\static\app\ayuda\manual.md"

INTRO = """# Manual de usuario · Skycel

Este manual explica, paso a paso, cómo usar el sistema. Hay dos formas de entrar: **JSystem** (el programa de la computadora de la tienda) y la **versión web** (en el celular o en cualquier computadora: `https://skycelsys.ddns.net/app`). Las dos muestran la misma información. Cada pantalla tiene su capítulo, con el mismo nombre que en el menú.

**¿Tienes una duda?** En JSystem pulsa **F1** en cualquier pantalla y se abre la explicación de esa pantalla. En la web, toca el signo de interrogación de arriba.
"""

# ───────────────────────────── Primeros pasos ─────────────────────────────
PRIMEROS_COMUN = """## Primeros pasos

### Cómo funciona
Todo lo que se captura (ventas, inventario, caja) se guarda en un **servidor** en la oficina. Por eso lo que haces en tu tienda lo ven los demás al momento, según lo que cada rol puede ver. Si se va el internet, JSystem sigue funcionando en lo más importante (ver «Trabajar sin conexión»): se guarda en la computadora y se envía solo cuando regresa la conexión.

### Entrar al sistema
1. Escribe tu **usuario** y tu **contraseña**.
{entrar}
3. Solo verás las secciones que tu rol permite.
4. Al terminar, **cierra sesión** ({salir}). Así cada venta queda a nombre de quien la hizo.

@@WEB web-login.png | La pantalla de acceso.@@
@@WL - **①** **Usuario:** el que te dio el administrador.
@@WL - **②** **Contraseña.**
@@WL - **③** **Entrar.**

> No compartas tu contraseña. Si la olvidas, un administrador la cambia en **Empleados**.

### Escribir montos y teléfonos
Los campos de dinero ponen solos el signo **$** y las comas: escribes `1299.5` y se ve **$1,299.50**. Solo aceptan números y **dos decimales**. Los teléfonos son de **10 dígitos** y no dejan escribir más. {formato}

### Si te cambian de sucursal
En las computadoras de las tiendas (JSystem), **la sucursal con la que se trabaja es la de la computadora**, no la del alta del usuario: el encargado o vendedor que inicia sesión ahí es el **encargado de turno** de esa tienda mientras dure su sesión, con los permisos de encargado (abajo de su nombre dice «Encargado de turno»). En la web, un encargado trabaja con su tienda y el apoyo elige la sucursal al entrar. Los técnicos trabajan en el taller. {cambio}

### Moverse por el programa
- El **menú de la izquierda** tiene todas las secciones: Ventas, Inventario, Finanzas, Clientes, Taller y Administración.
{moverse}
"""

PRIMEROS_JS = PRIMEROS_COMUN.format(
    entrar="2. Si es tu computadora, puedes marcar **Recordar mi contraseña en este equipo**. En una computadora compartida déjalo sin marcar.",
    salir="el botón de salida, arriba a la derecha",
    formato="Los teléfonos se ven agrupados, por ejemplo **757-123-4567**.",
    cambio="Si un administrador te cambia de sucursal o de puesto mientras trabajas, JSystem lo detecta en un minuto y te avisa: pulsa **Volver a entrar ahora**. Si estás cobrando, termina la venta y elige **Más tarde** (te vuelve a avisar en 5 minutos). Un vendedor o un administrador usa la **sucursal que tiene configurada la computadora** (ver «Configuración»).",
    moverse="""- **F1** abre esta ayuda en el tema de la pantalla donde estás. **Ctrl + 1 … 9** abre las primeras secciones del menú.
- Arriba a la derecha están **Ayuda**, **Avisos** (el número rojo son los que no has leído), **Configuración** de esta computadora, el **tema** (la luna o el sol), **Cambiar mi contraseña** (la llave) y **Cerrar sesión**.
- **Tema claro u oscuro:** pulsa la luna para pasar al tema oscuro (descansa la vista en un local con poca luz) y el sol para volver al claro. Se recuerda en esta computadora y la pantalla en la que estás se vuelve a abrir con los colores nuevos. Si prefieres otros colores, en **Configuración › Este equipo › Apariencia** eliges la **gama del tema oscuro**: Grafito (gris, la de fábrica), Pizarra (azul oscuro), Negro puro, Medianoche (violeta), Bosque (verde) o Café (cálido).
- En el menú de la izquierda los grupos (**Ventas, Inventario, Finanzas…**) se **abren y se cierran** con un clic en su nombre y se recuerda cuáles dejaste abiertos; el grupo de la pantalla en la que estás siempre está abierto. Ctrl + 1 … 9 siguen abriendo las primeras secciones aunque su grupo esté cerrado. Para cambiar tu contraseña: pulsa la llave, escribe la actual y la nueva dos veces (mínimo 8 caracteres).
- Cuando hay una **actualización** de JSystem lista, sale un recuadro en la esquina: haz clic para instalarla en ese momento (se cierra y se vuelve a abrir solo) o déjala: se instala al cerrar el programa.
- Si arriba no aparece ningún aviso de color, todo va bien. Si aparece uno, se perdió la conexión o hay ventas esperando enviarse.

@@IMG inicio.png | La pantalla de inicio de JSystem. Haz clic en la imagen para verla más grande.@@
@@L - **①** **El menú de la izquierda.** Los grupos (Ventas, Inventario, Finanzas…) se abren y se cierran con un clic.
@@L - **②** **Accesos rápidos** a las pantallas que más usas.
@@L - **③** **Los números del día:** ventas, tickets, existencias bajas, traspasos, cuentas por pagar y órdenes en el taller. Si usas **Tareas**, también salen **Tareas por hacer hoy** (en rojo, cuántas ya van atrasadas) y, si eres encargado o administrador, **Tareas por revisar**. Haz clic en uno para abrir su pantalla.
@@L - **④** **Ventas de los últimos 7 días.** Hoy es la barra azul fuerte.
@@L - **⑤** **Saldo de caja** de la tienda, con lo que entró y salió.
@@L - **⑥** **Ayuda, avisos, configuración, tema, contraseña y salir.**

> **Consejo:** si trabajas de noche o con poca luz, pulsa la **luna** (⑥) y todo el programa pasa al **tema oscuro**; con el **sol** vuelves al claro.

@@IMG pos-oscuro.png | El mismo punto de venta con el tema oscuro. El botón del sol cambia de vuelta al tema claro.@@
""")

PRIMEROS_WEB = PRIMEROS_COMUN.format(
    entrar="2. Pulsa **Entrar**.",
    salir="el botón de abajo del menú",
    formato="El signo $ aparece dentro del campo y el monto se completa a dos decimales al salir de él.",
    cambio="En la web, la sesión se pone al día sola (cada par de minutos y al volver a la pestaña). Un vendedor (apoyo) **elige la sucursal donde va a trabajar cada vez que entra** (no puede seguir sin elegirla) y puede cambiarla arriba durante el día.",
    moverse="""- En el celular hay un acceso rápido abajo: **Inicio, Vender, Inventario y Caja**.
- **Ajustes** sirve para cambiar tu contraseña; el administrador también define ahí las formas de pago y el logo del negocio.
- El indicador de conexión te dice si estás en línea o si hay cosas guardadas esperando enviarse.

@@WEB web-menu.png | El inicio en el celular.@@
@@WL - **①** **Ayuda, avisos, ajustes y salir.** El número rojo de la campana son los avisos que no has leído.
@@WL - **②** **Nueva venta,** si tu rol vende.
@@WL - **③** **Los números del día** (ventas, tickets, bajo stock, traspasos, por pagar y órdenes en el taller, según tu rol). Si usas **Tareas** verás **Tareas por hacer hoy** (en rojo, cuántas van atrasadas) y, si revisas, **Tareas por revisar**. Toca uno para abrir su pantalla.
@@WL - **④** **El acceso rápido de abajo:** Inicio, Vender, Inventario y Caja.

@@WEB web-ajustes.png | Ajustes: tu contraseña y, para el administrador, las formas de pago y el logo.@@
@@WL - **①** **Cambiar mi contraseña:** escribe la actual y la nueva (mínimo 8 caracteres).
@@WL - **②** **Formas de pago** (administrador): si el negocio acepta tarjeta.

""")

# ───────────────────────────── Roles ─────────────────────────────
ROLES = """## Roles y permisos

Cada persona tiene un rol, y el sistema solo le muestra lo que le corresponde.

| Puede… | Vendedor | Encargado | Administrador | Técnico |
|---|---|---|---|---|
| Vender y cobrar | Sí | Sí | Sí | No |
| Abrir y cerrar la caja de su tienda | Sí | Sí | Sí | No |
| Registrar entradas y salidas de efectivo | No | Sí | Sí | No |
| Pedir una devolución | Sí | Sí | Sí | No |
| Aprobar o rechazar devoluciones | No | Sí | Sí | No |
| Cancelar una venta | No | Sí | Sí | No |
| Recibir equipos para reparar y entregarlos | Sí | Sí | Sí | No |
| Trabajar en el taller (reparar, avisar que está lista) | No | No | Sí | Sí |
| Garantías | Sí | Sí | Sí | No |
| Clientes: ver | Sí | Sí | Sí | No |
| Clientes: crear y editar | No | Sí | Sí | No |
| Cuentas por cobrar | No | Sí | Sí | No |
| Compras y cuentas por pagar | No | No | Sí | No |
| Traspasos | No | Sí | Sí | Solo el **técnico encargado**, de su taller |
| Inventario físico | No | Sí | Sí | No |
| Reportes de ventas (por ticket y por artículo) | No | Sí | Sí | No |
| Reportes de Gerencia (resultados, utilidad, inventario valorizado) | No | No | Sí | No |
| Ver cuánto costó la mercancía y a qué proveedor se compró | No | No | Sí | No |
| Ajustar las existencias de accesorios | No | Sí | Sí | No |
| Registrar y editar productos y precios | No | No | Sí | No |
| Descuentos, nómina y comisiones | No | No | Sí | No |
| Configuración de la computadora (servidor, impresora, ticket) | No | Sí | Sí | No |
| Empleados | No | No | Sí | No |
| Ver y marcar sus tareas del día | Sí | Sí | Sí | Sí |
| Ver las tareas de toda la tienda y su cumplimiento | No | Sí | Sí | No |
| Asignar tareas puntuales y revisar lo que se hizo | No | Sí | Sí | No |
| Armar las rutinas de actividades de las tiendas | No | No | Sí | No |

> Un **encargado** solo ve la información de su tienda, y de fábrica **no ve costos ni proveedores** (eso es solo del administrador); el **técnico encargado** sí ve el costo de las refacciones de las órdenes que trabaja.
> Un **encargado** ve solo su tienda. Un **administrador** puede cambiar de sucursal o ver todas. Un **técnico** solo ve las órdenes del taller.
> El usuario **root** (y quien root autorice) puede cambiar lo que puede hacer cada rol en **Permisos** (sección Administración). La tabla de arriba es lo que trae el sistema de fábrica.

@@IMG permisos.png | Permisos: qué puede hacer cada rol (solo root y quien root autorice).@@
@@L - **①** **Aviso:** los cambios se guardan al momento y el servidor los aplica de inmediato; root siempre puede todo.
@@L - **②** **Los roles:** una columna por cada tipo de usuario.
@@L - **③** **Los grupos** de acciones: ventas, inventario, finanzas, taller…
@@L - **④** **Las casillas:** marca lo que puede hacer cada rol. El menú de quien ya tiene la sesión abierta se actualiza cuando vuelve a entrar.


@@WEB web-permisos.png | Permisos (solo root y quien root autorice). En pantallas angostas la tabla se desliza hacia un lado.@@
@@WL - **①** **Aviso:** los cambios se guardan al instante; la persona los ve al abrir o recargar la pantalla.
@@WL - **②** **Un grupo de acciones** (Ventas, Inventario, Finanzas, Taller), con una columna por rol.
@@WL - **③** **Casilla:** marca lo que ese rol puede hacer.

"""

# ───────────────────────────── Punto de Venta ─────────────────────────────
POS_JS = """## Punto de Venta

Aquí se cobra. A la izquierda está el **catálogo** (lo que vendes) y a la derecha el **carrito**, el **cliente** y el **pago**.

### Antes de empezar
La caja de tu tienda debe estar **abierta**. Si está cerrada, el sistema te pide abrirla con su fondo inicial. Sin caja abierta no se puede cobrar.

### Cómo vender
1. Pulsa **F2** y escribe parte del nombre o el código del artículo (o pasa el lector de códigos). También puedes elegir una categoría: **Todos, Equipos, Accesorios o Servicios**; con las flechas **←** y **→** del teclado cambias de categoría.
2. Pulsa **Enter** o haz clic en el producto: se agrega al carrito. Con el lector de códigos se agrega solo.
3. Cuando el carrito esté listo pulsa **Cobrar** (o **F9**): se abre la **ventana de cobro** con el total a cobrar.
4. Elige la **forma de pago**: Efectivo, Transferencia o Mixto (el cliente paga una parte de cada forma: escribe cuánto va en cada una y solo deja cobrar cuando cuadra con el total). La tarjeta aparece solo si el administrador la habilita. A quien tiene el permiso de **crédito personal** (por omisión, administración) también le aparece **A crédito**, para entregar mercancía a un conocido o familiar sin cobrarla toda (ver «Crédito personal» más abajo).
5. En efectivo el cursor ya está en **Monto recibido**: escribe lo que recibes (o pulsa **Exacto** si paga justo). El sistema muestra el **cambio**: en verde si alcanza, en rojo si falta dinero. Pulsa **Enter** (o **Confirmar cobro**) y entrega el ticket. Si das doble clic por error, el sistema cobra **una sola vez**.

@@IMG pos.png | El punto de venta: el catálogo a la izquierda; el carrito, el cliente y el botón de cobrar a la derecha.@@
@@L - **①** **Buscador** (tecla **F2**): escribe parte del nombre o el código, o pasa el lector.
@@L - **②** **El producto.** Un clic o **Enter** lo agrega al carrito; a la derecha ves cuántos hay.
@@L - **③** **El carrito:** **−** y **+** cambian la cantidad, la etiqueta pide un descuento y el bote quita el renglón.
@@L - **④** **Cobrar** (tecla **F9**) abre la ventana de cobro; muestra el total.

@@IMG pos-cobro.png | La ventana de cobro: el cursor ya está en «Monto recibido».@@
@@L - **①** **Método de pago:** Efectivo, Transferencia o Mixto.
@@L - **②** **Monto recibido:** escribe lo que te dan; el cursor ya está aquí.
@@L - **③** **Exacto:** cuando el cliente paga justo.
@@L - **④** **Cambio:** verde si alcanza, rojo si falta.
@@L - **⑤** **Confirmar cobro** (o **Enter**): registra la venta y saca el ticket.

> **Consejo:** para cobrar sin tocar el ratón: **F2** busca, **Enter** agrega, **F9** cobra, escribes el monto y **Enter** confirma.

Los precios ya **incluyen IVA**. Los descuentos que define el administrador se aplican solos.

### Equipos (celulares y tablets)
Cada equipo se vende por su **IMEI o número de serie**.
1. Al agregar un equipo, escribe o escanea su **IMEI**. El sistema revisa que esté disponible en tu tienda.
2. Elige si se lleva **al contado** o **a crédito (PayJoy)**.
3. Con PayJoy captura el **enganche**, el **plazo** (3, 6, 9 o 12 meses) y con qué se pagó el enganche. El sistema no calcula pagos semanales: eso lo da PayJoy.
4. Cada equipo es un renglón aparte; no se le puede subir la cantidad.

> **Un carrito es una sola venta**: un folio y un ticket con todos los artículos, aunque se paguen de varias formas (por ejemplo, un equipo con PayJoy y accesorios en efectivo). El ticket dice cuánto se pagó hoy y cuánto financia PayJoy. Solo el efectivo entra al cajón.

### Accesorios y servicios
Entran directo al carrito. Si agregas el mismo otra vez, sube la cantidad. El sistema no deja vender más de lo que hay en existencia. Los **servicios** no se agotan: en vez de existencia muestran **∞**.

### Pedir un descuento
1. En el renglón del carrito pulsa el botón de la **etiqueta** (Solicitar descuento).
2. Elige si pides el **monto a descontar** o el **precio final** (por ejemplo, «que quede en $450»), escribe la cifra **por pieza** y el **motivo**.
3. Un administrador recibe el aviso y la **aprueba** o la **rechaza**. Mientras tanto el renglón dice «esperando a un administrador».
4. Si la aprueba, el importe baja solo. La aprobación sirve **una vez**, para ese artículo y por unas horas; si cambias la cantidad o quitas el renglón, hay que pedirla de nuevo.

Pedir descuentos necesita conexión.

### Promoción al vender un equipo
Si hay una promoción activa, al agregar junto con un equipo un chip, una mica o un protector, el renglón dice **🎁 Promoción de equipo** y ya trae el precio rebajado. No tienes que capturar nada. Solo las primeras piezas reciben la promoción (ver «Descuentos»).

### Corregir el carrito
- **+** y **−** cambian la cantidad de la línea marcada (la última que agregaste se marca sola). Con **−** en la última pieza, la línea se quita.
- **Supr** quita la línea marcada. También sirve el bote de basura de la línea.
- **Limpiar carrito** borra todo.
- Mientras escribes en un campo, **+**, **−** y **Supr** son texto normal.

### Cliente
El cliente es **opcional**: sin marcar **Registrar cliente**, la venta queda de **mostrador**. Si lo marcas, escribe el **teléfono (10 dígitos)** y pulsa **Buscar**. Si ya existe, aparece su nombre; si no, escribe el nombre y pulsa **Registrar**. **F4** te lleva a esos campos.

### Historial de ventas
El botón **Historial de ventas** lista las ventas y permite **reimprimir** el ticket. Sale igual que el original (todos los artículos con su IMEI, el enganche y el plazo de PayJoy, la forma de pago), solo que sin el efectivo recibido ni el cambio.

Encargados y administradores también pueden **cancelar** una venta: se regresan las piezas y se liberan los IMEI. **No** se puede cancelar una venta que salió de una orden de servicio, que ya tiene una devolución, o que tiene una cuenta por cobrar con abonos. En esos casos se usa **Devoluciones**.

### Mensajes comunes
- **«La caja está cerrada»**: ábrela con su fondo inicial y vuelve a cobrar.
- **«Sin stock»** o **«Stock limitado»**: ya no hay más piezas de ese producto en la tienda.
- **«El IMEI no está disponible»**: el equipo ya se vendió, está en otra tienda o en traspaso, o está mal escrito. Búscalo en **Equipos**.

> En la **web** el punto de venta es más sencillo y necesita conexión. Para pagos mixtos, PayJoy o cambios, usa JSystem en la tienda.

### Crédito personal
Solo con el permiso *Dar mercancía a crédito a conocidos o familiares* (**Permisos**, grupo Ventas; por omisión, administración). Antes de cobrar marca **Registrar cliente** y busca o registra a la persona: **un crédito siempre es a un cliente registrado**. Al elegir **A crédito** en la ventana de cobro escribes el **abono de hoy** (puede ser $0), con qué se paga (efectivo o transferencia) y la **fecha límite** (30 días por omisión). Se entrega la mercancía, solo el abono entra a la caja (si es en efectivo) y **el saldo queda como cuenta por cobrar** del cliente, donde se cobra después con **Abonar**. El ticket dice lo pagado hoy y el saldo a crédito. Necesita conexión con el servidor y no se combina con un equipo a crédito PayJoy. Cualquier otra venta que se intente dejar a medias de pagar sin ese permiso la rechaza el servidor.

"""

POS_WEB = """## Punto de Venta

Aquí se cobra. En la computadora, a la izquierda está el **catálogo** y a la derecha el **carrito**, el **cliente** y el **pago**; en el celular van una debajo de la otra. En la web el punto de venta necesita conexión: sin internet, usa JSystem en la tienda.

### Antes de empezar
La caja de tu tienda debe estar **abierta**. Si está cerrada, aparece el formulario para abrirla con su fondo inicial. Sin caja abierta no se puede cobrar.

### Cómo vender
1. Escribe en el buscador parte del nombre, el código o el IMEI, o elige una categoría (Equipos, Accesorios…).
2. Toca el producto para agregarlo al carrito. Si tocas el mismo accesorio otra vez, sube la cantidad (sin pasar de las piezas que hay).
3. Elige la **forma de pago**: **Efectivo**, **Transferencia** o **Mixto**. La tarjeta aparece solo si el administrador la habilita en **Ajustes**. A quien tiene el permiso de **crédito personal** (por omisión, administración) también le aparece **A crédito**, para entregar mercancía a un conocido o familiar sin cobrarla toda (ver «Crédito personal» más abajo).
4. En efectivo escribe lo que **recibes**; el sistema calcula el **cambio**.
5. Pulsa **Cobrar**. Si tocas dos veces por error, el sistema cobra **una sola vez**.

@@WEB web-pos.png | El punto de venta: busca y toca el producto para agregarlo.@@
@@WL - **①** **Buscador:** por nombre, código, modelo o IMEI.
@@WL - **②** **Categorías** para filtrar el catálogo.
@@WL - **③** **El producto:** toca para agregarlo al carrito. Si trae descuento, ves el precio de lista tachado y el que se cobra.
@@WL - **④** **Cerrar caja:** termina el turno y genera el corte.

@@WEB web-pos-carrito.png | El carrito de compra.@@
@@WL - **①** **Cada renglón:** su cantidad y su precio. El precio tiene candado: no se cambia a mano.
@@WL - **②** **Pedir descuento** para ese artículo.
@@WL - **③** **El total** de la venta.

@@WEB web-pos-cobro.png | Cliente, forma de pago y cobro.@@
@@WL - **①** **Cliente** (opcional): sin marcarlo, la venta es de mostrador.
@@WL - **②** **Forma de pago:** efectivo, transferencia o mixto.
@@WL - **③** **Monto recibido** en efectivo; abajo ves lo que falta por cobrar y el cambio.
@@WL - **④** **Cobrar:** guarda la venta y genera el ticket.

Con pago **Mixto**, el cliente paga una parte de cada forma: escribe cuánto va en efectivo y cuánto en transferencia. El sistema te dice cuánto falta o cuánto se pasa y solo deja cobrar cuando **cuadra** con el total. En el cajón entra únicamente lo que se pagó en efectivo.

Los precios ya **incluyen IVA** y los descuentos del administrador se aplican solos.

### Equipos (celulares y tablets)
Cada equipo se vende por su **IMEI o número de serie**. En el catálogo cada modelo muestra sus unidades disponibles; toca la que se lleva el cliente (cada una dice su IMEI, su condición y su precio).
1. El equipo entra al carrito y se pregunta si es **al contado** o **a crédito (PayJoy)**.
2. Con PayJoy captura el **enganche**, el **plazo** (3, 6, 9 o 12 meses) y con qué se pagó el enganche. El sistema no calcula pagos semanales: eso lo da PayJoy.
3. Un equipo no lleva cantidad: cada uno es un renglón con su IMEI.

> **Un carrito es una sola venta**: un folio y un ticket con todos los artículos, aunque se paguen de varias formas (por ejemplo, un equipo con PayJoy y accesorios en efectivo). El ticket dice cuánto se pagó hoy y cuánto financia PayJoy.

### Promoción al vender un equipo
Si hay una promoción activa, al agregar junto con un equipo un chip, una mica o un protector, el renglón dice **Promoción de equipo** y ya trae el precio rebajado. No capturas nada. Solo las primeras piezas reciben la promoción (ver «Descuentos»).

### Pedir un descuento
1. En el renglón toca **Pedir descuento**.
2. Elige si pides el **monto a descontar** o el **precio final** (por ejemplo, «que quede en $450»), escribe la cifra **por pieza** y el **motivo**.
3. Un administrador la **aprueba** o la **rechaza**. Mientras tanto el renglón dice «Esperando respuesta del administrador».
4. Si la aprueba, el importe baja solo. La aprobación sirve **una vez**, para ese artículo y por unas horas.

### Cliente
El cliente es **opcional**: sin marcar **Registrar cliente**, la venta queda de **mostrador**. Si lo marcas, escribe el **teléfono (10 dígitos)** y pulsa **Buscar**. Si no existe, escribe su nombre y pulsa **Registrar**.

### Mensajes comunes
- **«La caja está cerrada»**: ábrela con su fondo inicial y vuelve a cobrar.
- **«Stock insuficiente»**: ya no hay más piezas de ese producto en la tienda.
- **«El IMEI no está disponible»**: el equipo ya se vendió, está en otra tienda, en traspaso o en garantía, o está mal escrito. Búscalo en **Equipos**.
- **«El precio de … es $X»**: los precios se definen en Inventario; el punto de venta no los cambia.

### Crédito personal
Solo con el permiso *Dar mercancía a crédito a conocidos o familiares* (**Permisos**, grupo Ventas; por omisión, administración). Antes de cobrar marca **Registrar cliente** y busca o registra a la persona: **un crédito siempre es a un cliente registrado**. Al elegir **A crédito** como forma de pago aparecen el **abono de hoy** (puede ser $0), con qué se paga (efectivo o transferencia) y la **fecha límite** (30 días por omisión). Se entrega la mercancía, solo el abono entra a la caja (si es en efectivo) y **el saldo queda como cuenta por cobrar** del cliente, donde se cobra después con **Abonar**. Un equipo PayJoy no se combina con un crédito personal: cóbralos por separado.
"""

# ───────────────────────────── Caja ─────────────────────────────
CAJA = """## Caja

La caja es tu **turno de trabajo**: se **abre** al empezar el día con un fondo, se vende, y se **cierra** al terminar contando el efectivo. Al cerrar queda guardado un **corte** con todo el detalle. Cualquier empleado de la tienda puede abrir o cerrar la caja; solo puede haber un turno abierto por caja.

@@IMG caja.png | La pantalla de Caja con el turno abierto.@@
@@L - **①** **Nuevo movimiento:** registra dinero que entra o sale del cajón fuera de una venta (encargado y administrador).
@@L - **②** **Cerrar caja:** termina el turno y genera el corte.
@@L - **③** **Tienda, caja y período:** el administrador elige la tienda y la caja; por omisión se ve el día de hoy.
@@L - **④** **El turno:** quién abrió la caja y desde cuándo.
@@L - **⑤** **Las cifras:** el efectivo que debe haber en el cajón, las entradas, las salidas y cuántos movimientos hay.
@@L - **⑥** **Motivos, Nueva caja, Resumen y Cortes:** el catálogo de motivos de los movimientos, dar de alta otra caja, un resumen del período y los cortes de turnos anteriores.
@@L - **⑦** **Los movimientos:** las entradas en verde y las salidas en rojo, con su motivo y quién las hizo. Se pueden buscar y exportar.

@@WEB web-caja.png | La pantalla de Caja con el turno abierto.@@
@@WL - **①** **Nuevo movimiento:** una entrada o salida de efectivo fuera de una venta (encargado y administrador).
@@WL - **②** **El turno:** quién abrió la caja y el efectivo que debe haber, con cómo se calcula.
@@WL - **③** **Cerrar caja (corte):** termina el turno.

### Abrir la caja
1. Entra a **Caja** y pulsa **Abrir caja** (el punto de venta también lo ofrece si está cerrada).
2. Cuenta el efectivo del cajón y captúralo como **fondo inicial**. El sistema sugiere lo que se dejó al cerrar ayer (con un enlace para usarlo).
3. Si lo que contaste no coincide con lo que esperaba el sistema, la diferencia queda como **ajuste de apertura**.


### Durante el turno
Con la caja abierta, arriba ves la cuenta del cajón: **fondo inicial + ventas en efectivo + entradas − salidas = efectivo esperado** (lo que debe haber en el cajón ahora).
- Las **entradas** incluyen abonos de clientes y anticipos; las **salidas** son gastos, retiros y devoluciones en efectivo.
- **Nuevo movimiento** (encargado y administrador) registra dinero que entra o sale del cajón fuera de una venta: un gasto, un pago, un retiro. Elige siempre el **motivo** y escribe una nota clara.
- Las ventas con tarjeta o transferencia, y la parte financiada por PayJoy, **no** meten dinero al cajón.

### Cerrar la caja (corte)
La ventana de cierre te guía con **tres cuadros numerados** y un resumen:
1. **Cuenta el efectivo del cajón** (billetes y monedas) y escribe el total en el primer campo. El sistema **no te dice cuánto debería haber** antes de que lo captures: así el conteo es honesto.
2. **¿Cuánto se queda para mañana?** Es el fondo del siguiente turno (por omisión, el fondo con que abriste; el enlace **Dejar el mismo fondo de hoy** lo vuelve a poner). Lo demás se retira del cajón.
3. **Observaciones** (opcional): por ejemplo, un billete roto o un retiro que no se anotó.
4. Mientras escribes, el cuadro de abajo te dice **cuánto se retira del cajón** y **cuánto se queda**. Si el fondo es mayor a lo que contaste, avisa en rojo y el botón **Cerrar caja y generar corte** no se activa. Antes de cerrar te pregunta una última vez con las cifras.
5. Se abre el **corte**: ahí ves el efectivo esperado, lo contado y si **cuadra**, hay **faltante** o hay **sobrante**.

@@WEB web-caja-cierre.png | El cierre de caja, en tres pasos.@@
@@WL - **①** **Efectivo contado:** el total de billetes y monedas del cajón.
@@WL - **②** **Cuánto se queda para mañana:** el fondo del siguiente turno.
@@WL - **③** **Observaciones** (opcional).
@@WL - **④** **Cerrar caja y generar corte:** se activa cuando lo contado alcanza para dejar ese fondo.

@@IMG corte.png | El corte de caja de un turno ya cerrado.@@
@@L - **①** **Esperado, contado y diferencia:** si la diferencia es **cero**, el corte cuadró; en rojo hay **faltante** y en ámbar, **sobrante**.
@@L - **②** **Ver ventas y movimientos:** cada venta y cada movimiento de efectivo del turno.
@@L - **③** **Corregir cierre** (solo administrador): cambia lo contado o lo que se dejó para mañana, y queda registrado quién y por qué.

### Avisos de caja para la administración
El sistema avisa a los administradores (en **Avisos**) para que revisen a tiempo. Solo avisa: no bloquea ni cambia nada.
- **Corte con diferencia:** al cerrar una caja con un **faltante o sobrante de $200 o más**.
- **Apertura distinta:** al abrir con **$50 o más** de diferencia contra lo que se dejó en el cajón al cerrar (tomando en cuenta lo que se haya movido con la caja cerrada, como un traslado que llega a la bodega).
- **Cajas sin cerrar:** cada mañana, a las 7:20, un solo aviso con las cajas que siguen abiertas desde un día anterior.

### Cortes anteriores
**Cortes** guarda el historial. Abre cualquiera para ver su detalle (ventas por forma de pago, movimientos, quién abrió y quién cerró) e **imprimirlo**.{resumen}

### Corregir un corte ya cerrado (solo administrador)
Si quien cerró se equivocó al contar o al decidir lo que deja para mañana, abre el corte y pulsa **Corregir cierre**. Escribe lo que había de verdad en el cajón, lo que se dejó para mañana y el **motivo** (obligatorio).
- Cambian lo **contado**, la **diferencia**, lo **retirado** y lo que **queda para mañana**. Lo que el sistema esperaba y las ventas y movimientos del turno **no** cambian: son lo que de verdad ocurrió.
- El corte queda marcado como **corregido**, con quién lo corrigió, cuándo, por qué y **lo que se había contado antes**. Se puede corregir más de una vez.
- Si el faltante de ese corte **ya se descontó en una nómina**, la nómina se **regulariza sola**: si la línea sigue pendiente, el descuento cambia al faltante nuevo (o se quita si ya no hay faltante); si ya se pagó, la diferencia va a la línea del mismo empleado en la **nómina abierta** (un descuento extra o una devolución). Si no hay período abierto, el sistema lo avisa y no cambia nada: abre el período y vuelve a corregir.
- Si el corte no tenía faltante y ahora sí, el sistema avisa: se cobra con la nómina del período que incluye su fecha de cierre; si ese período ya se cerró, agrégalo como deducción en Nómina.
- Un corte de **servicios** ya confirmado se corrige con **Reabrir**.
- **Agregar, cambiar o quitar movimientos de efectivo del corte** (solo administrador): en el detalle del corte, pestaña **Movimientos de efectivo**, pulsa **Agregar movimiento**; elige el motivo (es una entrada o una salida), el monto, una nota y **por qué** se corrige. **Cambiar** y **Quitar** funcionan sobre lo que registró una persona **y sobre lo que registran la apertura y el cierre del turno** (**Fondo de apertura**, **Ajuste de apertura** y **Retiro por cierre de caja**; de esos solo cambia el monto, no el motivo). Si cambias el **retiro del cierre**, lo que queda en la caja para mañana se ajusta (lo contado menos el retiro) y el esperado y la diferencia del corte no cambian. Las ventas, los abonos y las devoluciones no se tocan aquí. El **efectivo esperado** y la **diferencia** se recalculan y, si el faltante ya estaba en la nómina, la nómina se ajusta.
- Ejemplo: se cobró la entrega de una reparación pero se registró en el sistema hasta el día siguiente. El primer turno tuvo un **sobrante** y el segundo un **faltante**. Agrega una **entrada** al primer corte (por lo que se cobró) y una **salida** al segundo (el cobro que ya se había contado antes): los dos cuadran y en total no cambia el dinero de la caja.

### Revisar un corte a detalle (encargado y administrador)
Para comprobar que todo lo vendido y todo el efectivo quedó bien registrado, abre un corte y pulsa **Ver ventas y movimientos**. Muestra, de todo el turno:
- **Ventas:** una por una, con la hora, quién vendió, el cliente, la forma de pago y **todo lo que se llevó el cliente**. Cada equipo sale con su **IMEI** y si fue **al contado** o con **PayJoy** (enganche y plazo). Las canceladas aparecen marcadas y no suman.
- **⚠ Revisar:** el sistema compara el efectivo que cada venta debió dejar en el cajón con el que quedó registrado. Si no coinciden (por ejemplo, una venta en efectivo sin su entrada en la caja), la marca. Arriba aparece cuántas hay por revisar.
- **Equipos vendidos:** cada equipo del turno con su IMEI, para ver cuáles fueron al contado y cuáles con PayJoy.
- **Movimientos de efectivo:** cada entrada y salida con su motivo, su nota y quién la registró. Se pueden filtrar por persona o por tipo.
{exportar}Un encargado solo ve los cortes de su tienda; el administrador, los de todas. Necesita conexión.

### Caja de la bodega
La **bodega** también tiene su caja: ahí llega el **efectivo de las ventas de las tiendas**.
1. Un administrador entra a **Caja**, elige la **bodega** en el selector de sucursal y pulsa **Nueva caja**.
2. Cada día se **abre** con su fondo, como cualquier caja.
3. Cuando una tienda entrega su efectivo, la tienda registra **una sola salida** con el motivo **Traslado a bodega**. El sistema registra **solo** la entrada correspondiente, con el motivo **Efectivo de sucursal**, en la caja de **Administración** (la sucursal cuyo nombre lleva «Administración») o, si no hay, en la de la bodega; la entrada dice de qué tienda viene y queda ligada a la salida. **«Efectivo de sucursal» ya no se captura a mano.** Si se corrige o se quita el traslado de un corte cerrado, la entrada se ajusta o se quita sola. Si no existe una caja de Administración o de bodega (o hay varias sin una principal), el traslado se guarda igual y los administradores reciben un aviso para crearla. En la nota escribe de qué día es.
4. Al final del día se **cierra** con su corte.
"""
CAJA_JS = CAJA.format(
    resumen=" Si después de cerrar llegan ventas hechas sin conexión con fecha de ese turno, el corte avisa que fue **modificado después del cierre**.\n\n**Resumen del período** saca el total de un rango de fechas y se puede exportar.",
    exportar="En JSystem se puede **exportar a Excel**. ")
CAJA_WEB = CAJA.format(
    resumen=" Si después de cerrar llegan ventas hechas sin conexión con fecha de ese turno, el corte avisa que fue **modificado después del cierre**.",
    exportar="")

# ───────────────────────────── Devoluciones ─────────────────────────────
DEVOLUCIONES = """## Devoluciones

Sirven para regresar un producto vendido: se le **reembolsa** al cliente o se le da **otro producto a cambio**. Hay un plazo para devolver (por omisión, 15 días; el administrador lo cambia en Configuración).

@@IMG devoluciones.png | La lista de devoluciones. Con doble clic en una se abre su detalle.@@
@@L - **①** **Nueva devolución:** abre el formulario para pedir una.
@@L - **②** **Filtro de estado:** por omisión muestra solo las **Pendientes**; elige **Todas** para ver también las procesadas y las rechazadas.
@@L - **③** **La lista:** folio, venta, cliente, tipo (reembolso o cambio), monto, motivo y estado (ámbar pendiente, verde procesada, rojo rechazada).
@@L - **④** **Los totales:** pendientes de aprobar, procesadas, monto devuelto y rechazadas.

@@WEB web-devoluciones.png | La pantalla de devoluciones.@@
@@WL - **①** **Solicitar devolución:** escribe el número de venta (está en el ticket) y pulsa **Consultar**.
@@WL - **②** **Historial:** las devoluciones pendientes de aprobar o todas.

### Pedir una devolución
1. Entra a **Devoluciones** y pulsa **Nueva devolución**.
2. **Busca la venta** (por folio) y elige los artículos que regresan y la cantidad. En los equipos, elige cada IMEI.
3. Escribe el **motivo**.
4. Marca si el artículo está en **buen estado** (regresa a inventario) o **dañado** (se da de baja).
5. Elige cómo se resuelve. **Reembolso**: se devuelve el dinero; si es en efectivo, sale de la caja (debe estar abierta). **Cambio**: el cliente se lleva otro producto, que debe valer **igual o más** que lo devuelto; si vale más, se cobra la diferencia.
   - En **Cambio**, el sistema carga los productos de la sucursal de la venta (con existencia) y se busca escribiendo el nombre. Si no carga, aparece **Reintentar**.
   - Al elegir el producto se llena el **precio de entrega** con el que tiene hoy en el sistema. Si se debe **entregar a otro precio** (por ejemplo, el cliente recibió un artículo equivocado de $100 y el correcto cuesta $199, pero se le deja en $100), cámbialo en ese campo o pulsa **Dejarlo al precio de lo devuelto**. Aparece el aviso de **precio especial**.
   - Lo que se lleva sigue sin poder valer menos que lo devuelto.
6. Pulsa **Solicitar devolución**.

@@IMG devolucion-nueva.png | El formulario para pedir una devolución, ya con la venta buscada.@@
@@L - **①** **Venta:** escribe el número del ticket y pulsa **Buscar**. En verde dice hasta cuándo se puede devolver.
@@L - **②** **Qué se devuelve:** marca cada artículo, la cantidad y si regresa **en buen estado**.
@@L - **③** **Cómo se resuelve:** **Reembolso** (se devuelve el dinero) o **Cambio** (se lleva otro producto).
@@L - **④** **Motivo:** obligatorio; queda registrado.
@@L - **⑤** **Solicitar devolución:** la manda a aprobación.

@@IMG devolucion-detalle.png | El detalle de una devolución pendiente, con su cambio a precio especial.@@
@@L - **①** **Lo que se devuelve y lo que se lleva el cliente,** renglón por renglón.
@@L - **②** **Precio especial:** el producto que se lleva sale por menos de su precio de lista; solo un **administrador** puede aprobarlo.
@@L - **③** **Aprobar y ejecutar:** hace el reembolso o el cambio (y genera la venta nueva).
@@L - **④** **Rechazar:** pide el motivo del rechazo.

### Aprobar o rechazar
Un **encargado** o **administrador** revisa la solicitud y pulsa **Aprobar y ejecutar** (mueve el inventario y el dinero) o **Rechazar** (con el motivo). Hasta que se aprueba, no cambia nada.

Un cambio con **precio especial** (un producto que se entrega por menos de lo que cuesta en el sistema) lo aprueba **solo un administrador**: el encargado puede rechazarlo, pero no aprobarlo. En el detalle se ve el precio de lista junto al precio al que se entrega.

> Una venta con una devolución pedida o ya hecha no se puede cancelar.
"""

# ───────────────────────────── Inventario ─────────────────────────────
EDITAR_ARTICULOS = """### Editar un artículo (Editar artículos, administrador)
En **Inventario › Editar artículos** se corrige un artículo ya registrado (equipo, accesorio, servicio o refacción) en la misma vista del alta, sin crear uno nuevo.
1. Escanea la etiqueta o escribe el **código** y pulsa **Enter**. Un equipo se busca por su **IMEI o serie**.
2. En **Datos del artículo** corrige código, categorías, descripción, color o garantía; **Quedará como** muestra el nombre final. Esto cambia en **todas las sucursales**. La categoría nueva debe ser del mismo tipo (un accesorio no se vuelve refacción).
3. En **Datos por sucursal** elige en **Aplicar en** si el cambio va a **todas las sucursales** o solo a una, y corrige precio de venta, precio de compra, proveedor, sección o stock mínimo. La sección solo se cambia eligiendo una sucursal. La tabla **Cómo está hoy** muestra lo que tiene cada una.
4. Con **Aplicar también a los otros colores del modelo** el cambio llega a todos los colores; el color y el código de cada uno no se tocan.
5. Pulsa **Guardar cambios**, revisa la lista de lo que va a cambiar y confirma.

**Códigos que comparten ficha.** A veces varios códigos quedaron registrados como un mismo artículo (por ejemplo, la batería de tres modelos): comparten nombre, categoría, color y garantía. Al buscar uno, la pantalla avisa **Comparte ficha con…** y en **Aplicar a** eliges:
- **Solo el código que buscaste** (así viene): precio, costo, proveedor, sección y mínimo cambian solo en él. Si además cambias su nombre, categoría, color o garantía, queda marcado **Separar este código en su propia ficha**.
- **Los códigos de la ficha**: el cambio, también el de precios, llega a todos.

Para **corregir una ficha mal compartida**, busca un código, marca **Separar** (o cambia su descripción), revisa que **Quedará como** sea un nombre que no tenga otro artículo y guarda. Se lleva sus existencias, ventas e historial. Repite con los demás; el último que quede ya no comparte y se corrige como cualquiera. Los descuentos y promociones puestos a la ficha original no pasan a la nueva.

Solo se guarda lo que modificas. Cuando las sucursales tienen valores distintos el campo sale vacío con la palabra **Varía**: si lo dejas vacío, cada una conserva el suyo. Si algo no se puede (por ejemplo, un código que ya usa otro artículo), no cambia nada. **Si cambias el código, las etiquetas ya impresas dejan de servir.** En un equipo, el IMEI y la condición son de la unidad que buscaste; el precio y el costo cambian en las unidades **disponibles** del modelo, y el mínimo se pone en **Equipos**."""

PRECIOS_JS = """### Cambiar precios de varios artículos (Precios, administrador)
En **Finanzas › Precios** el administrador ve **todos los artículos** (accesorios, servicios y equipos) con su precio actual, su costo y su existencia. Busca por nombre o categoría y filtra por tipo.
@@IMG precios.png | La pantalla de Precios: elige artículos y usa los botones de arriba.@@
@@L - **①** **Cambiar precio, Descuento o liquidación y Quitar descuento:** se activan al elegir uno o varios artículos.
@@L - **②** **Búsqueda y filtro** por nombre, categoría o tipo.
@@L - **③** **La lista:** precio de venta (un rango si varía entre sucursales), costo y existencias.
@@L - **④** **Descuento vigente:** lo que se aplicará solo al cobrar.

Con **Juntar colores** (marcado al entrar) cada renglón es un **modelo**: la columna **Color** dice qué colores tiene y la existencia es la suma de todos. Al cambiar el precio o poner un descuento, llega a **todos sus colores**; para tocar un solo color, quita la marca. Si los colores tenían precios distintos y pones un precio nuevo, el sistema te avisa antes de igualarlos. Las existencias y los códigos de las etiquetas siguen siendo por color.

1. Elige uno o varios renglones (con **Ctrl** o **Shift**).
2. **Cambiar precio**: escribe un precio nuevo para todos, o sube o baja un **porcentaje** o una **cantidad en pesos**; puedes **redondear** (al peso, a $5 o a $10). Antes de aplicar ves cómo queda cada artículo y el sistema avisa si alguno quedaría **por debajo de su costo**.
3. El precio llega a **todas las sucursales y a la bodega** (las existencias y los equipos disponibles). Las ventas ya hechas no cambian.
4. **Descuento o liquidación**: pon un descuento (porcentaje o monto fijo) a los artículos elegidos, **hasta que lo quites**, **hasta una fecha** o **entre dos fechas**. Se aplica solo al cobrar y la columna **Descuento vigente** lo muestra. **Quitar descuento** lo desactiva."""

PRECIOS_WEB = """### Cambiar precios de varios artículos (Precios, administrador)
En **Finanzas › Precios** el administrador ve **todos los artículos** (accesorios, servicios y equipos) con su precio actual, su costo y su existencia. Busca por nombre, categoría o color y filtra por tipo.

Con **Juntar colores** (marcado al entrar) cada renglón es un **modelo**: la columna **Color** dice qué colores tiene y la existencia es la suma de todos. Al cambiar el precio o poner un descuento, llega a **todos sus colores**; para tocar un solo color, quita la marca. Si los colores tenían precios distintos y pones un precio nuevo, el sistema te avisa antes de igualarlos. Las existencias y los códigos de las etiquetas siguen siendo por color.

1. Marca la casilla de uno o varios renglones (en computadora, con **Shift** marcas un tramo; la casilla del encabezado marca todos los que se ven). Los botones quedan siempre abajo (en el celular dicen **Cambiar precio**, **Descuento** y **Quitar**). Si al buscar o filtrar un renglón marcado deja de verse, se desmarca.
2. **Cambiar precio**: escribe un precio nuevo para todos, o sube o baja un **porcentaje** o una **cantidad en pesos**; puedes **redondear** (al peso, a $5 o a $10). Antes de aplicar ves cómo queda cada artículo y el sistema avisa si alguno quedaría **por debajo de su costo**.
3. El precio llega a **todas las sucursales y a la bodega** (las existencias y los equipos disponibles). Las ventas ya hechas no cambian.
4. **Descuento o liquidación**: pon un descuento (porcentaje o monto fijo) a los artículos elegidos, **hasta que lo quites**, **hasta una fecha** o **entre dos fechas**. Se aplica solo al cobrar y la columna **Descuento vigente** lo muestra. **Quitar descuento** lo desactiva."""

AJUSTES_JS = """### Ajustar existencias de una sucursal (Ajuste de existencias, administrador)
En **Inventario › Ajuste de existencias** se descuenta mercancía dañada u obsoleta, se incrementa o se marca como rezagada una **lista** de artículos de la sucursal que elijas. Sirve para accesorios y refacciones, y para equipos por su IMEI.
1. Elige la **Sucursal** y **Qué hacer**: descontar, incrementar, marcar como rezagada o quitar la marca.
2. Para descontar o incrementar elige el **Motivo** (con **Otro** hay que explicar en **Notas**).
3. Arma la lista. En **Escaneando**, cada lectura suma **1** pieza; si el código no existe en esa tienda suena un aviso. En **Por cantidad**, escribe el código o el nombre, pon la cantidad y pulsa **Agregar**.
4. Revisa la lista: la cantidad se puede corregir escribiendo encima, **Quedará** muestra cómo queda la existencia y con la **✕** se quita un renglón.
5. Pulsa **Descontar** (o **Incrementar**, **Marcar rezagadas**) y confirma.

**Nada cambia antes de confirmar**, y la lista se aplica completa o no se aplica: si un renglón no se puede (por ejemplo, quieres descontar más de lo que hay), se dice cuál y no cambia nada. Lo descontado y lo incrementado queda en el **Control de mermas** con su motivo y quién lo hizo.

**Rezagada** es solo una marca: la mercancía sigue en existencias y a la venta. **Ver rezagadas de la sucursal** muestra lo marcado y permite quitarle la marca. Un **equipo** no se incrementa por cantidad: se da de alta o se reactiva en **Equipos**. Un **encargado** sigue ajustando de un artículo a la vez desde **Inventario**, solo en su sucursal."""

AJUSTES_WEB = """### Ajustar existencias de una sucursal (Ajuste de existencias, administrador)
En **Inventario › Ajuste de existencias** se descuenta mercancía dañada u obsoleta, se incrementa o se marca como rezagada una **lista** de artículos de la sucursal que elijas. Sirve para accesorios y refacciones, y para equipos por su IMEI.
1. Elige la **Sucursal** y **Qué hacer**: descontar, incrementar, marcar como rezagada o quitar la marca.
2. Para descontar o incrementar elige el **Motivo** (con **Otro** hay que explicar en **Notas**).
3. Arma la lista. En **Escaneando** (con lector de código de barras, o escribiendo el código y pulsando **Enter**), cada lectura suma **1** pieza; si el código no existe en esa tienda suena un aviso. En **Por cantidad**, escribe el código o el nombre, pon la cantidad y pulsa **Agregar**.
4. Revisa la lista: la cantidad se puede corregir escribiendo encima, **Quedará** muestra cómo queda la existencia y con la **✕** se quita un renglón.
5. Pulsa **Descontar** (o **Incrementar**, **Marcar rezagadas**) y confirma.

Si cambias de pantalla antes de aplicar, la lista **se conserva** mientras no cierres la aplicación o la pestaña.

**Nada cambia antes de confirmar**, y la lista se aplica completa o no se aplica: si un renglón no se puede (por ejemplo, quieres descontar más de lo que hay), se dice cuál y no cambia nada. Lo descontado y lo incrementado queda en el **Control de mermas** con su motivo y quién lo hizo.

**Rezagada** es solo una marca: la mercancía sigue en existencias y a la venta. **Ver rezagadas** (en el celular, **Rezagadas**) muestra lo marcado y permite quitarle la marca. Un **equipo** no se incrementa por cantidad: se da de alta o se reactiva en **Equipos**. Un **encargado** sigue ajustando de un artículo a la vez desde **Inventario**, solo en su sucursal."""

INVENTARIO_JS = """## Inventario

Muestra los productos de **tu tienda**: existencia, precio y el mínimo que conviene tener.

### Qué muestra
Cada producto con su nombre, código, existencia y precios (el costo y el proveedor solo los ve un administrador). Los de **poca existencia** aparecen marcados y el menú dice cuántos son. Por omisión la lista **no muestra los artículos agotados** (el filtro de existencias dice **Con stock**): para verlos elige **Sin Stock** (solo los agotados) o **Todos** (todo). Los **servicios** no tienen existencia: muestran **∞** y no entran en «Sin stock» ni «Stock bajo». Al pie de la tabla ves el conteo de lo que se muestra. **Valorización** da el valor del inventario a costo y a precio de venta, y **Exportar** lo saca a Excel.

@@IMG inventario.png | El inventario de la tienda de esta computadora.@@
@@L - **①** **Buscador** por nombre o código.
@@L - **②** **Filtros** de categoría y de existencias. Por omisión la lista dice **Con stock** y no muestra lo agotado; elige **Sin Stock** o **Todos** para verlo.
@@L - **③** **Nuevo producto** (administrador).
@@L - **④** **Acciones de cada renglón:** copiar el código, imprimir etiquetas, **+** entrada, **−** salida e historial de cambios. Los datos de un artículo se corrigen en **Editar artículos**.
@@L - **⑤** **La existencia:** verde es normal, amarillo está baja y rojo se agotó.

### Inventario general: dónde hay cada artículo
Son **dos vistas separadas** en el menú: **Inventario** (la tienda de esta computadora: ver, entradas y salidas) e **Inventario general** (todas las tiendas y la bodega). En el general escribe el nombre, el código o el IMEI y la tabla muestra en qué sucursales hay y cuánto. Con **Solicitar traspaso** (en las demás tiendas) eliges la cantidad y la solicitud le llega a esa tienda. Necesita conexión. Junto al buscador, la lista **Accesorios y equipos** deja ver **solo accesorios**, **solo refacciones** (las piezas del taller) o **solo equipos**.

En cada fila, el botón de copiar deja el **código** listo para pegarlo. Un **equipo** no tiene código: con **Ver IMEI** salen los IMEI o series disponibles en esa tienda, para copiar uno (el icono, o **Ctrl+C**) o **Copiar todos**.

Un **administrador** también puede corregir las existencias de un accesorio en cualquiera de esas tiendas (la propia incluida), sin tenerla configurada en su equipo: en la fila de la tienda están los botones **+** (entrada) y **−** (salida); se pide el motivo, como siempre, y al terminar la búsqueda se repite para ver la existencia nueva. Los equipos (celulares y tablets) se siguen manejando por IMEI en **Equipos**.
@@IMG general.png | El inventario general: dónde hay un artículo en todas las tiendas y la bodega.@@
@@L - **①** **Buscador:** escribe al menos dos letras del nombre, el código o el IMEI.
@@L - **②** **Solicitar traspaso** a la tienda que tiene el artículo (no sale en tu propia tienda).
@@L - **③** **+** y **−** (administrador): corrige la existencia de un accesorio en esa tienda; pide el motivo.
@@L - **④** **Tipo:** muestra accesorios y equipos, solo accesorios, solo refacciones o solo equipos.

### Refacciones (piezas del taller)
Las piezas para reparar equipos (pantallas, baterías, tapas…) son de un tipo aparte: **Refacción**. Se llevan con existencias y código como un accesorio, pero **no aparecen en el Punto de Venta**: se usan en las órdenes de servicio y se piden y mandan en traspasos. Tienen su propia categoría principal, **Refacciones**, y su propio filtro **Solo refacciones** en el inventario general. Las piezas que el técnico compra para una orden se dan de alta solas en **Refacciones › General**. Para crear una categoría de refacciones, al dar de alta la categoría principal elige el tipo **Refacciones (piezas del taller)**.

### Registrar y repartir la mercancía que llega (Recibir mercancía)
Para varios artículos a la vez, sobre todo cuando solo cambia el color, usa **Inventario › Recibir mercancía**. Es para accesorios y refacciones; los equipos se registran por su IMEI en **Equipos**.
1. Elige el **proveedor** y la **categoría** (escribe parte del nombre para buscarla) y captura el **modelo**, el **costo** y el **precio de venta**. Estos datos se quedan puestos.
2. Por cada color: elige el **color**, escribe las piezas **recibidas**, si ya sabes cuántas van a cada tienda anótalo en **Para…**, y pulsa **Enter**.
3. Si el artículo ya existe, puedes **escanear su código**: cada lectura suma una pieza. A lo que ya existe solo se le suma existencia; conserva su precio.
4. Pulsa **Registrar** (o **Ctrl+Enter**): se dan de alta y salen las etiquetas, una por pieza. Para repetirlas usa el botón de la impresora del renglón.
5. Ve separando y corrige en la lista cuánto le toca a cada tienda. **Se queda** es lo que no se envía.
6. Al final pulsa **Crear envíos**: se crea un envío por tienda y cada una confirma al recibirlo. Lo que aún no estaba registrado se registra en ese momento.
La lista se guarda en la computadora: puedes salir de la pantalla y volver. Cuando termines pulsa **Nueva recepción** para vaciarla.

### Registrar un producto nuevo (administrador)
1. Pulsa **Nuevo producto**.
2. Elige la **categoría principal** y, en cascada, sus subcategorías. Escribe el nombre; abajo verás la **vista previa** del nombre completo.
3. Captura precios y existencia. Los **equipos** no llevan código: se registran con su **IMEI** (uno por línea) y se ven en **Equipos**.
4. En los **accesorios** puedes dejar marcada la casilla **Imprimir las etiquetas con el código al registrar**: al guardar sale una etiqueta por cada pieza.

### Imprimir etiquetas
Cualquier empleado puede imprimir las etiquetas de un **accesorio**: en la columna **Acciones** pulsa la **impresora**, escribe cuántas etiquetas (por omisión, la existencia) y pulsa **Imprimir**. La etiqueta lleva el nombre, el **código de barras**, el código (en negritas y grande, para encontrar el artículo de un vistazo) y el precio. En una etiqueta baja, como una de 30 × 14 mm, el nombre se omite para dejarle lugar al código y, si el código es largo, también el precio. **Un código largo con letras no cabe en una etiqueta chica:** en una de 30 mm, más de 11 caracteres dejan las barras tan finas que el lector no las reconoce; por eso conviene que los códigos de los artículos con etiqueta tengan **11 caracteres o menos** (los códigos que son solo números, como los de barras de fábrica, sí caben hasta 15 dígitos). La impresora y el tamaño del papel se configuran en **Configuración › Etiquetas** (ver «Configuración»).

### Secciones del local
Las **secciones** son los lugares donde se acomoda la mercancía (vitrina, mostrador, bodega…). Con ellas se hace el inventario físico. El administrador las crea, renombra, vacía hacia otra y elimina en **Inventario › Catálogos › Secciones**. A cada artículo se le asigna su sección en **Editar artículos** (accesorios) o en **Equipos** (equipos).

### Cambiar precios y existencia
- Los datos de un producto (código, nombre, precios, mínimo, proveedor, color, garantía) los corrige un **administrador** en **Editar artículos** (abajo). Al cambiar el código o el nombre se corrige en todas las sucursales y documentos.
- **Los precios son generales**: en **Editar artículos** viene elegido **Todas las sucursales** (y en **Precios** el cambio llega a todas), también para los **servicios**.
- Un **encargado** o administrador puede ajustar la existencia de un **accesorio**. **Siempre se pide el motivo** (robo, daño, error de captura…). Si lo hace un encargado, a los administradores les llega un aviso.
- Los **equipos** no se ajustan por cantidad: cada uno tiene su IMEI, y su existencia cambia con una compra, venta, traspaso o inventario físico.
- Un encargado o administrador puede marcar un producto como **rezagado** si no se mueve.

{precios}

{editar}

{ajustes}

### Eliminar lo mal registrado (Eliminar registros, administrador)
En **Inventario › Eliminar registros** se quita lo que se capturó mal, está repetido o ya no se maneja. **Nada se borra para siempre**: deja de verse y de venderse, las ventas y compras anteriores se conservan, y se puede **restaurar**.

**Un artículo:** escanea su código (o el IMEI) o escribe parte del nombre, y elígelo. Puedes **Quitar de aquí** (solo de una sucursal) o **Eliminar el artículo completo**. Antes de confirmar se muestran las piezas que se quitarán: salen como **corrección de captura**, no como merma.

**Un equipo capturado por error:** búscalo por su IMEI y pulsa **Anular**. El IMEI queda libre para capturarlo bien. Solo se anula un equipo disponible que **nunca se ha vendido**; si ya se vendió y ya no está, se descuenta en **Ajuste de existencias**.

**No se puede eliminar** lo que tiene un traspaso sin terminar, una orden de servicio abierta o un inventario físico sin cerrar: la pantalla dice cuál. Eliminar **no deshace** una compra ni un pago.

**Catálogos sin uso:** lista las categorías, descripciones, colores, secciones y proveedores que ningún artículo usa. Haz clic en los que sobran y pulsa **Eliminar marcados**. Revisa antes: puede haber alguno que creaste para usarlo pronto.

**Eliminados:** muestra qué se quitó, quién, cuándo y por qué, con el botón **Restaurar**. Un equipo no se restaura si su IMEI ya se volvió a capturar. Un código eliminado en una sucursal no se vuelve a capturar ahí: se restaura.

### Movimientos
**Movimientos** muestra el historial de cada cambio de existencia (ventas, devoluciones, traspasos, ajustes), con la fecha y quién lo hizo.

### Copiar el código
En la columna **Acciones**, el botón de copiar deja el **código** del producto listo para pegarlo.
"""

INVENTARIO_WEB = """## Inventario

Muestra los productos de **tu tienda**: existencia, precio y el mínimo que conviene tener.

@@WEB web-inventario.png | El inventario de la sucursal.@@
@@WL - **①** **Equipos (IMEI):** los celulares y tablets, uno por uno.
@@WL - **②** **Nuevo producto** (administrador).
@@WL - **③** **Buscador** por nombre, código, marca o modelo.
@@WL - **④** **Un producto:** su código, categoría, precio y existencias. Tócalo para ver su detalle.

### Qué muestra
Cada producto con su nombre, código, existencia y precios (el costo y el proveedor solo los ve un administrador). Los de **poca existencia** aparecen marcados y el menú dice cuántos son. Los **servicios** no tienen existencia: muestran **∞**. Con **En todas las tiendas** buscas un artículo (por nombre, código o IMEI) en las demás sucursales y ves dónde hay (ahí también eliges **Solo accesorios**, **Solo refacciones** o **Solo equipos**); con **Pedir traspaso** le mandas la solicitud a esa tienda. En el mismo resultado, **Copiar código** deja el código listo para pegarlo y, en un equipo, **Ver IMEI** muestra los IMEI disponibles para copiarlos.

@@WEB web-inventario-general.png | Con «En todas las tiendas» se busca en las demás sucursales; el filtro deja ver solo accesorios, solo refacciones o solo equipos.@@
@@WL - **①** **Buscador:** nombre, código o IMEI del artículo.
@@WL - **②** **Tipo:** accesorios y equipos, solo accesorios, solo refacciones o solo equipos.
@@WL - **③** **El resultado:** en qué tienda hay y cuánto; **Pedir traspaso** se lo pide a esa tienda.

### Refacciones (piezas del taller)
Las piezas para reparar equipos (pantallas, baterías, tapas…) son de un tipo aparte: **Refacción**. Se llevan con existencias y código como un accesorio, pero **no aparecen en el Punto de Venta**: se usan en las órdenes de servicio y se piden y mandan en traspasos. Tienen su propia categoría principal, **Refacciones**, y su propio filtro **Solo refacciones** en el inventario general. Las piezas que el técnico compra para una orden se dan de alta solas en **Refacciones › General**. Para crear una categoría de refacciones, al dar de alta la categoría principal elige el tipo **Refacciones (piezas del taller)**.

### Registrar un producto nuevo (administrador)
1. Pulsa **Nuevo producto**.
2. Elige la **categoría principal** y, en cascada, sus subcategorías. Escribe el nombre; abajo verás la **vista previa** del nombre completo.
3. Captura precios y existencia. Los **equipos** no llevan código: se registran con su **IMEI** (uno por línea) y se ven en **Equipos**.

### Cambiar precios y existencia
- Los datos y los precios de un producto los corrige un **administrador** en **Editar artículos** (abajo); también se llega con el botón **Editar artículo** del detalle del producto.
- **Los precios son generales**: en **Editar artículos** viene elegido **Todas las sucursales** (y en **Precios** el cambio llega a todas), también para los **servicios**.
- Un **encargado** o administrador puede ajustar la existencia de un **accesorio**. **Siempre se pide el motivo** (robo, daño, error de captura…). Si lo hace un encargado, a los administradores les llega un aviso.
- Los **equipos** no se ajustan por cantidad: cada uno tiene su IMEI, y su existencia cambia con una compra, venta, traspaso o inventario físico.
- Un encargado o administrador puede marcar un producto como **rezagado** si no se mueve.

{precios}

{editar}

{ajustes}

### Movimientos
En el detalle de un producto se ven sus **movimientos** de los últimos 30 días (ventas, devoluciones, traspasos, ajustes), con la fecha y quién lo hizo. El historial completo de la sucursal está en JSystem.
"""

INVENTARIO_JS = INVENTARIO_JS.replace("{editar}", EDITAR_ARTICULOS).replace("{precios}", PRECIOS_JS).replace("{ajustes}", AJUSTES_JS)
INVENTARIO_WEB = INVENTARIO_WEB.replace("{editar}", EDITAR_ARTICULOS).replace("{precios}", PRECIOS_WEB).replace("{ajustes}", AJUSTES_WEB)

# ───────────────────────────── Equipos ─────────────────────────────
EQUIPOS = """## Equipos

Los **celulares y las tablets** no tienen un código por modelo: cada equipo se identifica por su **IMEI** (o su **número de serie**, en una tablet) y pertenece a un artículo. La existencia de un artículo son los equipos **disponibles** que hay de él.

### Qué muestra
Cada equipo con su IMEI, el artículo, su condición (**nuevo**, **seminuevo** o **reacondicionado**), su precio, su costo (si tu rol lo puede ver), los días que lleva en existencia, su **sección** y su estado. **Por artículo** resume cuántos hay de cada modelo.

@@IMG equipos.png | Los equipos de la sucursal, cada uno con su IMEI o número de serie.@@
@@L - **①** **Buscador** por IMEI, serie o nombre.
@@L - **②** **Filtros** de estado (por omisión, **Disponibles**) y de categoría.
@@L - **③** **Registrar equipos:** da de alta unidades nuevas (un IMEI por línea).
@@L - **④** **Acciones de cada equipo:** copiar el IMEI, **rastrearlo** (el icono de ruta), editar (administrador), marcar como **rezagado** y dar de baja.
@@L - **⑤** **Por artículo:** el resumen de cuántos hay de cada modelo.
@@L - **⑥** **Reactivar equipo** (administrador): busca un IMEI que ya existe en el sistema y lo deja disponible en la sucursal que elijas.

@@WEB web-equipos.png | Los equipos de la sucursal.@@
@@WL - **①** **Registrar equipos:** da de alta uno o varios por su IMEI o serie.
@@WL - **②** **Buscador** por IMEI, serie o nombre.
@@WL - **③** **Un equipo:** su estado, precio, costo, días en existencia y sección. Sus botones sirven para ver su historial, corregirlo, marcarlo rezagado o darlo de baja.
@@WL - **④** **El icono de ruta** abre el **Rastreo** de ese equipo.

### Registrar equipos
1. Pulsa **Registrar equipos** y elige el **artículo**. Si es un modelo o color nuevo, primero se registra en Inventario › Nuevo producto, con la categoría Equipos.
2. Escribe los IMEI, **uno por línea**. Para un seminuevo con su propio costo y precio: `350000000000029; seminuevo; 800; 1500`.
3. Captura el costo y el precio de venta y pulsa **Registrar**.

### Corregir y dar de baja
- Solo un **administrador** corrige un equipo (IMEI, artículo, precio, costo, condición, proveedor y sección). El IMEI y el artículo solo se cambian mientras no se haya vendido, traspasado ni mandado a garantía.
- **Rezagado** marca un equipo que no se mueve. **Dar de baja** lo saca de la existencia (robo, daño o error de captura) y **pide el motivo**.
- El icono de **ruta** abre el **Rastreo** de ese equipo: de dónde llegó, a dónde fue y a quién se vendió.
- **Reactivar equipo** (administrador, en JSystem junto a **Actualizar**): busca un IMEI en **todo el sistema** —aunque esté vendido, dado de baja o en otra sucursal— y lo deja disponible en la sucursal que elijas, con su motivo; queda en el historial y en Control de mermas. Un equipo que va en un traspaso no se reactiva hasta recibirlo o anular el traspaso. Si das de alta un IMEI que ya existe, el sistema te dice dónde está y cómo quedó.
- **Por artículo** permite poner el mismo precio a todas las unidades disponibles y un **mínimo de existencias** que avisa cuando quedan pocas.{precio_general}
{copiar}
### Vender, traspasar y devolver
En el **Punto de Venta** busca el equipo por su nombre o IMEI {escanear}. En **Traspasos**, los equipos viajan por IMEI. Una **devolución** de un equipo en buen estado lo regresa a la existencia.
"""
EQUIPOS_JS = EQUIPOS.format(copiar="- El botón de copiar deja el **IMEI** listo para pegarlo.\n", escanear="(o escanéalo)",
    precio_general=" En **Mismo precio para todos**, la casilla **En todas las sucursales y en la bodega** (solo administrador, marcada por omisión) pone el precio a las unidades disponibles de ese modelo en **todas** las tiendas, porque los precios son generales.")
EQUIPOS_WEB = EQUIPOS.format(copiar="", escanear="y toca la unidad", precio_general="")

# ───────────────────────────── Inventario físico ─────────────────────────────
INVFIS = """## Inventario físico

Es el conteo de lo que hay en el local, para compararlo con lo que dice el sistema. Lo hacen **dos personas**: el **encargado cuenta** y el **administrador confirma**. Contar **no cambia las existencias**: solo cambian cuando el administrador cierra el inventario. Está en **{donde}**.

@@IMG fisico-inicio.png | Inventario físico de una sucursal sin conteo en curso.@@
@@L - **①** **Sucursal:** el administrador elige de cuál ver el inventario.
@@L - **②** **Aperturar inventario:** empieza un conteo nuevo.
@@L - **③** **Inventarios anteriores:** su folio, fechas, lo que cubrió, quién contó y quién confirmó, su estado y cuántos faltantes y sobrantes tuvo.
@@L - **④** **Ver:** abre el resumen de ese inventario.

@@WEB web-fisico.png | El inventario físico de una sucursal sin conteo en curso.@@
@@WL - **①** **Aperturar inventario:** empieza un conteo nuevo.
@@WL - **②** **Inventarios anteriores:** con **Ver** abres el resumen de cada uno.

### Qué se va a inventariar
Al aperturar, el sistema pregunta qué cubre el inventario:
- **Toda la tienda** (recomendado para un conteo completo o una entrega de tienda): todo lo que hay en el sistema y no escaneas queda como faltante.
- **Solo las secciones que cuente**: conteo parcial; solo se revisan las secciones donde escaneaste algo.
- **Solo ciertas categorías**: por ejemplo solo equipos, solo micas o solo cargadores. Al marcar una categoría se marcan sus subcategorías.

### El encargado cuenta
1. Pulsa **Aperturar inventario** y elige qué se va a inventariar (ver arriba).
2. **Escanea** o escribe el código de cada producto (cada lectura suma una pieza) y el **IMEI** de cada equipo, uno por uno. Puedes pasar el **mismo código** varias veces seguidas y a la velocidad que quieras: no hay que esperar la respuesta entre una lectura y otra, y cada una se cuenta en orden. Lo **último que escaneas** sube hasta arriba de la tabla «Lo contado hasta ahora», y con la barra **Buscar en lo contado** (por código, nombre o IMEI) encuentras un artículo para confirmar su cantidad o corregirla con el lápiz; **Esc** limpia la búsqueda y regresa al campo de escaneo. El lápiz corrige una cantidad; en un equipo, la lista de IMEI permite quitar el que escaneaste por error.
3. Pulsa **Enviar a revisión** cuando termines.{previa} Se genera el **resumen** y se avisa a los administradores.

> Mientras cuentas, el sistema **no te dice cuántas piezas debería haber**: las diferencias se ven hasta que lo envías a revisión. Cuenta por zonas y evita vender o mover mercancía de esa zona mientras tanto.

@@IMG fisico-conteo.png | El conteo en curso: el encargado escanea y la lista crece.@@
@@L - **①** **Qué cubre:** el número del inventario, la sucursal, las categorías que se contarán y quién lo inició.
@@L - **②** **Campo de lectura:** escanea el código del producto o el IMEI del equipo (o escríbelo).
@@L - **③** **Cantidad y Contar:** normalmente es 1 pieza por lectura; pulsa **Contar** si no usas lector.
@@L - **④** **Lo contado hasta ahora:** código, artículo, sección y cantidad. Aquí no se ve lo que el sistema espera.
@@L - **⑤** **Corregir:** el lápiz cambia la cantidad de un accesorio; el icono del celular muestra los equipos contados.
@@L - **⑥** **Enviar a revisión:** cuando termines de contar.
@@L - **⑦** **Cancelar inventario:** descarta el conteo sin cambiar nada.

@@WEB web-fisico-conteo.png | El conteo en curso.@@
@@WL - **①** **Qué cubre** este inventario y quién lo inició.
@@WL - **②** **Campo de lectura:** escanea el código del producto o el IMEI del equipo.
@@WL - **③** **Contar:** suma la pieza si no usas lector.
@@WL - **④** **Lo contado hasta ahora:** con el lápiz corriges la cantidad. Aquí no ves lo que el sistema espera.

### El administrador confirma
1. Abre el inventario (arriba aparece qué sucursales tienen uno **por revisar**). El resumen muestra, por artículo, su **código**, lo que dice el sistema, lo contado, la diferencia y su valor **al costo y a precio de venta**. En los equipos, **Ver equipos** lista los IMEI que no se encontraron.
2. Para cada diferencia elige **Ajustar** (las existencias se corrigen al cerrar) o **Justificar** (no se ajusta; no pide motivo). **Ajustar** solo **marca** la decisión («Se ajustará»): las existencias no cambian hasta **Confirmar y cerrar inventario**, y puedes deshacerla. **Ajustar todo lo pendiente** decide las que falten. Lo que ya revisaste pasa **al final** de la tabla (más tenue) y puedes ocultarlo con **Ocultar las ya revisadas**, así arriba siempre queda lo que falta por decidir. Un equipo que **sobra** no se da de alta solo: se justifica o se registra en **Equipos**.
3. Si el encargado se equivocó en pocas piezas, pulsa **Corregir lo contado** (en un equipo, **Ver y corregir equipos** y marca **Sí estaba** o **No estaba**). Escribe la cantidad que hay **en físico ahora**; no pide motivo, pero queda registrado quién lo corrigió y cuánto había contado el encargado. Esa cantidad se compara con lo que el sistema tiene **hoy**, así que lo que se vendió desde que se contó no sale como faltante. Si lo que hay en físico es la misma cantidad que contaron, escríbela igual: se confirma y también se compara con lo de hoy. Si el sistema cambió desde que se escaneó (se vendió algo), la columna **Sistema** muestra los dos datos, por ejemplo «5 (hoy 3)»; si ya habías corregido la cantidad antes de esas ventas, pulsa **Poner al día** (las flechas circulares) para compararla con las existencias de hoy.
4. Si hay muchos errores, **Devolver para recontar**: el conteo regresa al encargado y las decisiones se borran.
5. Pulsa **Confirmar y cerrar inventario**. Se aplican los ajustes (a un accesorio se le suma o resta la diferencia; los equipos no encontrados se dan de baja) y queda en el **historial**. El inventario **nunca deja existencias negativas**: si algo que faltaba al contar se vendió o se envió antes de cerrar, no se descuenta otra vez; el artículo queda en **0** y a los administradores les llega un aviso con la lista para revisarlo.

@@IMG fisico-revision.png | El resumen en revisión: el administrador decide qué se ajusta.@@
@@L - **①** **Por revisar:** las sucursales que ya enviaron su conteo.
@@L - **②** **Las cifras:** artículos contados, faltantes y sobrantes con su valor al costo y a precio de venta, y cuántas diferencias faltan por decidir.
@@L - **③** **Filtros:** ver solo las diferencias y ocultar las que ya revisaste.
@@L - **④** **La tabla:** lo que dice el sistema, lo contado, la diferencia, su valor y la decisión tomada.
@@L - **⑤** **Decidir:** ⇄ corrige la cantidad contada, ✓ marca para **ajustar** y el lápiz **justifica** (no se ajusta); la flecha de regreso deshace la decisión.
@@L - **⑥** **Confirmar y cerrar inventario:** aplica los ajustes marcados.
@@L - **⑦** **Ajustar todo lo pendiente**, **Devolver para recontar** y **Cancelar inventario.**

@@WEB web-fisico-revision.png | El resumen en revisión.@@
@@WL - **①** **Por revisar:** las sucursales que ya enviaron su conteo.
@@WL - **②** **Las cifras:** artículos contados, faltantes y sobrantes con su valor, y las diferencias por decidir.
@@WL - **③** **Solo las diferencias:** oculta lo que cuadró.

@@WEB web-fisico-cierre.png | Al final del resumen: confirmar y cerrar.@@
@@WL - **①** **Confirmar y cerrar inventario:** aplica los ajustes marcados.
@@WL - **②** **Ajustar todo lo pendiente.**
@@WL - **③** **Devolver para recontar.**
@@WL - **④** **Cancelar inventario.**

> **¿Por qué dos valores?** El **costo** es lo que cuesta reponer lo que falta. El **precio de venta** es lo que se habría cobrado: si un artículo se vendió **sin pasarlo por el sistema**, quien se quedó con el dinero solo repone el costo y se queda con la **utilidad** (la diferencia entre las dos cifras; el resumen la muestra en cada tarjeta). Las cifras de dinero las ven solo quienes tienen permiso de ver costos (el encargado que cuenta no las ve).

El resumen se puede **imprimir** (con renglones de firma) y **exportar** a Excel. Un inventario sin terminar se puede **cancelar**: no cambia nada.
"""
INVFIS_JS = INVFIS.format(donde="Inventario › Inventario físico",
    previa=" Antes de enviarlo, el sistema **revisa lo que se movió en la tienda mientras contabas** (ventas, envíos y lo que llegó). Lo vendido o enviado después de contarlo no es problema; pero **lo que llegó y no se vendió debe estar en el estante**: si ese artículo no lo contaste (o lo contaste antes de que llegara), aparece marcado en ámbar para que lo cuentes. Puedes **Volver a contar** o **Enviar a revisión de todos modos**.")
INVFIS_WEB = INVFIS.format(donde="Inventario físico (menú de la izquierda)", previa="")

# ───────────────────────────── Control de mermas ─────────────────────────────
MERMAS = """## Control de mermas

Junta en un solo lugar todo lo que **cambió las existencias fuera de una venta, una devolución o un traspaso**: salidas y ajustes manuales de accesorios, bajas de equipos y ajustes de inventario físico. Para cada uno muestra **quién**, **cuándo**, **qué** (con su código o IMEI), **cuántas piezas**, **por qué** y **cuánto vale a costo**. Está en **Inventario › Control de mermas**.

- **Período y tienda:** el administrador elige la tienda (o todas) y el período (últimos 7 o 30 días, este mes o el mes pasado). Un encargado ve solo la suya.
- **Vistas:** **Por motivo**, **Por persona**, **Por tienda** y **Detalle**. Arriba aparecen la **pérdida a costo**, los **ajustes al alza** y la **principal causa**.
- **Todo cambio manual lleva su motivo:** al sacar, ajustar o dar de baja existencias hay que elegir un motivo. Sin motivo el sistema no lo registra.
- **Aviso al administrador:** cuando un encargado saca o ajusta existencias, o da de baja un equipo, a los administradores les llega un aviso con quién, qué, cuánto y por qué.
@@IMG mermas.png | El control de mermas del último mes, por motivo.@@
@@L - **①** **Tienda y período** que se consultan.
@@L - **②** **Las cifras:** la pérdida a costo, los ajustes al alza, los movimientos y la principal causa.
@@L - **③** **Vistas:** por motivo, por persona, por tienda (administrador) y el detalle.
@@L - **④** **La tabla** de la vista elegida: movimientos, piezas y valor a costo.
@@L - **⑤** **Exportar a Excel** lo que ves.
@@L - **⑥** **Qué cuenta y qué no:** las ventas, devoluciones y traspasos no aparecen aquí.

@@IMG mermas-detalle.png | El detalle: cada movimiento con quién, qué y por qué.@@
@@L - **①** **Detalle:** cada movimiento, uno por renglón.
@@L - **②** **La lista:** fecha y hora, tienda, quién lo hizo y de qué artículo (con su código o IMEI).
@@L - **③** **Cantidad y valor:** en verde lo que entró y en rojo lo que salió, con su valor a costo.
@@L - **④** **Motivo y nota** que escribió quien lo registró.

@@WEB web-mermas.png | El control de mermas.@@
@@WL - **①** **Tienda y período** que se consultan.
@@WL - **②** **Por motivo:** y también por persona, por tienda (administrador) y el detalle.
@@WL - **③** **Detalle:** cada movimiento con quién, qué y por qué.

"""

# ───────────────────────────── Rastreo de equipos ─────────────────────────────
RASTREO = """## Rastreo de equipos

La **historia completa de un equipo** (celular o tablet), desde que entra al sistema hasta dónde está hoy: de qué proveedor llegó, por qué tiendas pasó, a quién se vendió y qué reclamos de garantía tuvo. Sirve para contestar «¿dónde está este equipo?», «¿cuánto tiempo estuvo sin venderse?» o «¿a quién se lo vendimos?».

### Cómo rastrear un equipo
1. Entra a **Rastreo de equipos** (grupo **Inventario** del menú).
2. Escribe o **escanea** el IMEI o el número de serie y pulsa **Rastrear**.
3. También puedes llegar desde **Equipos**: el icono de **ruta** de cada equipo abre su rastreo.

@@IMG rastro.png | El rastreo de un equipo ya vendido.@@
@@L - **①** **Buscador:** el IMEI o el número de serie del equipo.
@@L - **②** **La ficha:** el artículo, su estado (disponible, vendido, en traspaso, en garantía, de baja…) y dónde está hoy.
@@L - **③** **Los números:** los días que estuvo en inventario (hasta su venta; si no se ha vendido, los que lleva), sus traspasos y sus garantías, y el **recorrido** por las tiendas.
@@L - **④** **Lo que le ha pasado,** en orden y con fecha y hora: cuándo ingresó y por qué compra, cada traspaso (de qué tienda salió y a cuál llegó), la venta (a quién, quién lo atendió y a qué precio), devoluciones, garantías, bajas y reactivaciones. Cada renglón dice quién lo registró.

@@IMG rastro2.png | Un equipo que se dio de baja por error y se reactivó en otra tienda.@@
@@L - **①** **La ficha:** hoy está disponible en Corpo.
@@L - **②** **El recorrido:** Bodega central, Zócalo y Corpo.
@@L - **③** **La baja y la reactivación:** quedan anotadas con quién las hizo y por qué.

@@WEB web-rastreo.png | El rastreo de un equipo en el celular.@@
@@WL - **①** **Buscador:** el IMEI o el número de serie.
@@WL - **②** **La ficha:** el artículo, su estado y dónde está hoy.
@@WL - **③** **Los números:** días en inventario, traspasos y garantías.

@@WEB web-rastreo-linea.png | El recorrido y la línea del tiempo.@@
@@WL - **①** **Recorrido:** las tiendas por las que pasó, en orden.
@@WL - **②** **Lo que le ha pasado:** del ingreso a la venta y la garantía, con fecha, hora y quién lo registró.

@@WEB web-rastreo-reactivado.png | Un equipo dado de baja por error y reactivado en otra tienda.@@
@@WL - **①** **Recorrido:** pasó por tres tiendas.
@@WL - **②** **La baja y la reactivación** quedan en la línea, con quién las hizo y el motivo.

### Cosas que conviene saber
- Un equipo que se registró antes de que existiera este historial empieza con **«Se registró en el sistema»**: lo anterior no se puede reconstruir.
- Un equipo que **no aparece** no está registrado con ese IMEI: revisa que lo hayas escrito completo.
- La venta se muestra con el nombre del cliente y quién atendió; el **costo** solo lo ve quien tiene permiso de ver costos.
- Si un administrador **reactiva** un equipo (por ejemplo, uno dado de baja por error), queda anotado en la línea con su motivo.
"""

# ───────────────────────────── Traspasos ─────────────────────────────
TRASPASOS = """## Traspasos

Mueven mercancía entre sucursales (y la bodega). Los manejan encargados y administradores; en el taller, también el **técnico encargado** (para pedir y recibir refacciones). Un técnico que no es el encargado no ve este módulo.

Cada traspaso tiene **un solo folio**: cuando una solicitud se acepta y se genera su envío, los dos llevan el mismo número, así que se siguen como uno solo.

@@IMG traspasos.png | La lista de traspasos de una tienda.@@
@@L - **①** **Nueva solicitud:** pides mercancía a otra tienda.
@@L - **②** **Nuevo envío:** mandas mercancía a otra tienda.
@@L - **③** **Tienda:** el administrador elige de cuál tienda ver los traspasos.
@@L - **④** **Pestañas:** los traspasos y los **faltantes por resolver**.
@@L - **⑤** **La lista:** número, tipo, si te lo piden o sale de tu tienda, origen, destino, productos y estado.

@@WEB web-traspasos.png | La pantalla de traspasos.@@
@@WL - **①** **Enviar mercancía:** mandas mercancía a otra tienda.
@@WL - **②** **Pedir mercancía:** la solicitas a otra tienda.
@@WL - **③** **Faltantes por resolver.**
@@WL - **④** **Un traspaso:** su número, si es envío o solicitud, de dónde a dónde va y su estado.

### Enviar mercancía
1. Entra a **Traspasos** y pulsa **Nuevo envío**.
2. Elige la tienda destino y agrega los productos{buscar}. Escribe la cantidad o, en equipos, elige los **IMEI** que viajan. Si **escaneas** (o escribes completo) el IMEI de un equipo, se **agrega solo** a la lista: ya no hay que buscarlo entre los IMEI disponibles.
3. Al confirmar, la mercancía **sale del inventario** de tu tienda y queda «en tránsito». En el detalle de un traspaso, cada equipo aparece en **su propio renglón con su IMEI completo**: quien recibe puede revisar uno por uno los que le llegan.
4. Si te equivocas antes de que la reciban, puedes **Anular** el envío.

### Pedir mercancía
Con **Nueva solicitud** le pides a otra tienda que te surta algo. En equipos eliges los **IMEI** concretos; en accesorios, la cantidad. **No se puede pedir más de lo que la otra tienda tiene.** La otra tienda la **acepta** (**Aceptar y enviar**, que genera el envío) o la **rechaza**.{editar}

### Recibir mercancía
1. Abre el traspaso que llegó y pulsa **Recibir**.
2. Compara lo que llegó con lo que dice el traspaso. Si todo llegó, pulsa **Confirmar recepción**.
3. Si falta algo, captura lo que sí llegó: lo que faltó queda como **faltante**.

@@IMG traspaso-detalle.png | El detalle de una solicitud pendiente.@@
@@L - **①** **La ruta** (de qué tienda a cuál) y quién lo creó.
@@L - **②** **Los productos** con su cantidad (los equipos, con su IMEI).
@@L - **③** **Las acciones** según el estado: **Aceptar y enviar**, **Rechazar**, **Editar solicitud** o **Anular**.

@@WEB web-traspaso-detalle.png | El detalle de una solicitud pendiente.@@
@@WL - **①** **El traspaso:** su estado, la ruta (de qué tienda a cuál), los productos con su cantidad y quién lo creó.
@@WL - **②** **Aceptar y enviar:** la tienda que surte acepta la solicitud y manda la mercancía.
@@WL - **③** **Rechazar:** escribe el motivo si no se puede surtir. Más abajo, **Anular solicitud**.

### Faltantes
**Faltantes por resolver** lista lo que no llegó. Cada faltante se resuelve de una de estas formas:
- **Recibido tarde**: apareció y se da de alta en la tienda.
- **Reintegrado al origen**: regresó a la tienda que lo envió.
- **Baja**: se da por perdido.
"""
TRASPASOS_JS = TRASPASOS.format(buscar=" (escribe parte del nombre, el código o el IMEI y elige de la lista)",
    editar="""

Quien pidió puede **Editar solicitud** mientras la otra tienda no la haya aceptado ni rechazado: cambia la tienda, agrega productos o quita los que ya estaban, y la solicitud vuelve a quedar como nueva para quien surte.

Un **administrador** puede corregir un traspaso aunque ya se haya completado o recibido con faltantes. En su detalle: **Reiniciar solicitud** la deja como nueva para atenderla otra vez, y **Editar solicitud** permite cambiar la tienda o los productos (también en un envío que no salió de una solicitud). El sistema **revierte lo que se movió** (la mercancía regresa a la tienda de origen, siempre que la otra tienda no la haya usado todavía; lo que se dio de baja como faltante no regresa). Siempre pide confirmación. **Cancelar traspaso** lo deshace en cualquier estado (en camino o ya recibido) y lo deja anulado junto con su solicitud; no se puede recuperar. Si quien no es administrador **anula** el envío de una solicitud antes de recibirlo, la solicitud vuelve sola a quedar por atender.""")
TRASPASOS_WEB = TRASPASOS.format(buscar="", editar="\n\nUn **administrador** puede corregir una solicitud ya aceptada o rechazada: en su detalle (o en el de su envío), **Reiniciar solicitud** revierte lo que se movió y la deja como nueva para atenderla otra vez. **Cancelar traspaso** lo deshace en cualquier estado y lo deja anulado.")

# ───────────────────────────── Clientes y cuentas ─────────────────────────────
CLIENTES = """## Clientes

Guarda el nombre, el teléfono y el correo de quien compra, y su **historial de compras**.

- **Nuevo cliente** y **editar**: encargados y administradores. Los vendedores solo consultan.
- Un cliente se **desactiva** (no se borra) para conservar su historial; solo lo hace un administrador.
- Al vender, escribir el teléfono de un cliente existente trae su registro.

@@IMG clientes.png | La lista de clientes.@@
@@L - **①** **Nuevo cliente:** lo da de alta con su teléfono (10 dígitos).
@@L - **②** **Buscador** por nombre, teléfono o correo.
@@L - **③** **Tipo:** regular, frecuente, VIP… según sus compras.
@@L - **④** **Acciones:** ver el detalle, editar y desactivar.
@@L - **⑤** **Exportar** la lista a Excel.

@@WEB web-clientes.png | La lista de clientes.@@
@@WL - **①** **Nuevo cliente:** lo da de alta con su teléfono (10 dígitos).
@@WL - **②** **Buscador** por nombre o teléfono.
@@WL - **③** **Un cliente:** su tipo (regular, frecuente o VIP). Tócalo para ver su detalle.

@@WEB web-cliente-detalle.png | El detalle de un cliente.@@
@@WL - **①** **Sus compras,** lo que ha gastado y sus puntos.
@@WL - **②** **Datos del cliente:** teléfono, correo y dirección.
@@WL - **③** **Editar** sus datos.
@@WL - **④** **Desactivar:** ya no aparece en la lista.

## Cuentas por Cobrar

Control de lo que los clientes le deben a la tienda y de sus pagos.

@@IMG cxc.png | La lista de cuentas por cobrar.@@
@@L - **①** **Nueva cuenta:** registra lo que un cliente debe.
@@L - **②** **Las cifras:** lo que está pendiente, lo vencido y cuántas cuentas siguen abiertas.
@@L - **③** **Buscador y filtro** por cliente, factura o estado.
@@L - **④** **Estado:** en rojo **Vencida**, en ámbar **Por cobrar**. Los días van en rojo cuando ya se pasó la fecha.
@@L - **⑤** **Acciones:** el billete registra un pago, el ojo muestra el detalle y el reloj, el historial de pagos.

@@WEB web-cxc.png | Las cuentas por cobrar.@@
@@WL - **①** **Buscador** por cliente o factura.
@@WL - **②** **Una cuenta:** su estado (vencida o por cobrar), lo que se debe y los días. Tócala para ver el detalle y abonar.

### Registrar una cuenta
Pulsa **Nueva cuenta** y captura el cliente, el monto y el **número de factura** (hasta 20 caracteres).

### Cobrar un abono
1. Abre la cuenta con el icono del ojo y pulsa **abonar**.
2. Escribe el monto y la forma de pago, y pulsa **Confirmar pago**.
3. El abono queda en el historial de la cuenta (icono del reloj). Si es en efectivo, entra a la caja del turno.

@@IMG cxc-pago.png | La ventana para registrar un pago.@@
@@L - **①** **Saldo pendiente** de la cuenta.
@@L - **②** **Monto** que el cliente abona ahora.
@@L - **③** **Método de pago:** efectivo, transferencia (y tarjeta si el negocio la acepta).
@@L - **④** **Confirmar pago:** lo guarda en el historial.

@@WEB web-cuenta-detalle.png | El detalle de una cuenta por cobrar.@@
@@WL - **①** **Los montos:** total, pagado y saldo pendiente.
@@WL - **②** **Información de la cuenta:** el cliente y las fechas de emisión y vencimiento.
@@WL - **③** **Registrar abono:** monto, método de pago y notas.

Un abono hecho **sin conexión** se guarda en la computadora y se envía solo después.
"""

# ───────────────────────────── Garantías ─────────────────────────────
GARANTIAS_COMUN = """## Garantías

Registra los reclamos de garantía de productos vendidos y su viaje hasta el proveedor y de regreso.

### Registrar una garantía
{pasos}

> Un **equipo o accesorio de las existencias** (aún sin vender) con una falla también va con el proveedor. {vitrina} No hay venta ni cliente. Mientras está fuera **no cuenta en la existencia** (de un accesorio sale **una pieza**) y vuelve cuando la garantía se entrega. Si el proveedor cambia un equipo por otro, captura el IMEI del equipo nuevo; un accesorio regresa con el mismo código.

> Si el producto se vendió con el **sistema anterior**, {anterior} captura la fecha de compra, el nombre del producto y los días de garantía (que aún deben estar vigentes) y, si los tienes, el IMEI, el folio y el proveedor.

@@IMG garantias.png | La lista de garantías.@@
@@L - **①** **Nueva garantía:** registra el reclamo de un cliente.
@@L - **②** **Filtros:** sucursal, búsqueda por folio, producto, IMEI, cliente o teléfono, y estado.
@@L - **③** **La lista:** folio, producto, cliente, falla, fecha límite y días que quedan.
@@L - **④** **Estado:** recibida, en proveedor, resuelta…
@@L - **⑤** **Los totales:** abiertas, vencidas, con el proveedor y listas para entregar.

@@WEB web-garantias.png | La lista de garantías.@@
@@WL - **①** **Recibir garantía:** registra el reclamo de un cliente.
@@WL - **②** **Buscador** por folio, producto, IMEI o cliente.
@@WL - **③** **Una garantía:** su estado y los días que quedan. Tócala para ver su detalle.

### El recorrido
| Paso | Quién lo registra |
|---|---|
| Recibido en sucursal → En tránsito a bodega | La sucursal |
| En tránsito a bodega → Recibido en bodega | Administrador |
| Recibido en bodega → En tránsito al proveedor → En el proveedor | Administrador |
| En el proveedor → Reparado, Cambio físico o Rechazado | Administrador |
| Reparado o Cambio físico → Viaje de retorno | Administrador |
| Viaje de retorno → Listo para entrega | La sucursal |
| Listo para entrega → Entregado | La sucursal |

Una garantía **rechazada** puede volver al cliente directamente (Listo para entrega) o con un viaje de retorno. El plazo para resolver una garantía es de **30 días hábiles** (lunes a viernes); la que se pasa aparece como vencida.
@@IMG garantia-detalle.png | El detalle de una garantía y su seguimiento.@@
@@L - **①** **El folio y el estado** actual.
@@L - **②** **Los datos:** la venta original, el producto con su IMEI, el cliente, quién la recibió, la falla, el proveedor y la fecha límite.
@@L - **③** **Seguimiento:** cada paso queda con su fecha y quién lo hizo.
@@L - **④** **El botón del siguiente paso** (por ejemplo, «Recibido en bodega»).


@@WEB web-garantia-detalle.png | El detalle de una garantía.@@
@@WL - **①** **Información de la garantía:** la venta, el producto con su IMEI, el contacto, la falla, el proveedor y la fecha límite.
@@WL - **②** **Avanzar estado:** el botón del siguiente paso (por ejemplo, «Recibido en bodega»).
@@WL - **③** **Bitácora:** cada paso con su fecha y quién lo hizo.

"""
GARANTIAS_JS = GARANTIAS_COMUN.format(
    pasos="""1. Entra a **Garantías** y pulsa **Nueva garantía**.
2. **Busca la venta** (por folio o por IMEI). El sistema revisa si el producto **sigue en garantía**.
3. Escribe el motivo del reclamo y los datos de contacto, y pulsa **Recibir producto**. Se genera un folio **GAR-…**.""",
    vitrina="En **Nueva garantía** marca «De las existencias», elige si es un **equipo** (escribe su IMEI) o un **accesorio** (escribe su código).",
    anterior="marca «Se vendió con el sistema anterior» y")
GARANTIAS_WEB = GARANTIAS_COMUN.format(
    pasos="""1. Entra a **Garantías** y pulsa **Recibir garantía**.
2. Elige de dónde viene el producto: **Venta de este sistema** (escribe el número de venta y el IMEI o código; **Revisar si todavía tiene garantía** te dice hasta cuándo cubre), **Venta anterior** o **De las existencias**.
3. Escribe la **falla reportada**, cómo se recibe y los datos de contacto, y pulsa **Recibir garantía**. Se genera un folio **GAR-…**.""",
    vitrina="Elige «De las existencias», luego si es un **equipo** (su IMEI) o un **accesorio** (su código).",
    anterior="elige «Venta anterior» y")

# ───────────────────────────── Órdenes de servicio ─────────────────────────────
ORDENES = """## Órdenes de Servicio

Cubre las reparaciones: se **recibe** el equipo en la tienda, se **repara** en el taller y se **entrega** al cliente.

@@IMG ordenes.png | La lista de órdenes de servicio. Con doble clic en una se ve su detalle y se trabaja.@@
@@L - **①** **Nueva orden:** recibe un equipo.
@@L - **②** **Los números:** recibidas, en reparación, listas para entrega y saldo por cobrar.
@@L - **③** **Filtros:** sucursal, búsqueda por folio, cliente, teléfono, equipo o IMEI, estado y fecha de ingreso.
@@L - **④** **Estado:** azul recibida, ámbar en reparación, verde lista para entrega.
@@L - **⑤** **Por recoger:** los equipos listos que el cliente no ha pasado a recoger.

### Recibir un equipo
1. Entra a **{entrada}** y pulsa **Nueva orden**.
2. Busca o captura al **cliente** (nombre y teléfono).
3. Captura marca, modelo, IMEI, **accesorios que deja**, **estado físico** y la **falla reportada**.
   - **Revisión rápida:** marca en cada punto (enciende, pantalla y táctil, botones, cámaras, bocina y micrófono, carga, señal y Wi-Fi, humedad) si está **Bien**, **Falla** o **No se pudo probar**. Es tu constancia de cómo llegó el equipo y sale impresa en el comprobante.
   - **Código de desbloqueo:** si el cliente te da su PIN o contraseña para poder probarlo, anótalo aquí. Si es un **patrón** de puntos, pulsa **Dibujar patrón** (en JSystem, el botón **Patrón**): toca el primer punto y arrastra sin soltar por los demás (mínimo 4); queda guardado como «Patrón: 1-5-9-8» y, al consultarlo, se ve **dibujado**. **Solo lo ve el taller**: no se imprime, no se manda por WhatsApp y se **borra solo** al entregar o cancelar la orden.
4. Escribe el **tiempo estimado**, en horas o días (por omisión, 3 horas; máximo 30 días). El sistema dice «Se le promete para el…» con día y hora.
5. Si el cliente deja un **anticipo**, regístralo con su forma de pago. En efectivo entra a la caja del turno.
6. Pulsa **Recibir equipo**. Se genera el folio **OS-…** que se le entrega al cliente.
7. **Imprime el comprobante** y entrégaselo al cliente (el programa te lo ofrece al terminar; también está en el botón **Comprobante** o **Imprimir comprobante** de la orden). Lleva el folio, el equipo, la falla, el anticipo, la fecha prometida, un **código QR** para seguir la reparación desde su celular y las condiciones del servicio. Que el cliente lo **firme**. Sale bien en impresoras de **58 mm** y de **80 mm**: en la web elige el papel arriba del comprobante (se recuerda en esa computadora); si el ticket es largo, JSystem lo reparte en varias hojas sin cortar el QR.
@@IMG orden-nueva.png | El formulario para recibir un equipo.@@
@@L - **①** **Cliente:** escribe el teléfono y pulsa **Buscar**; si no existe, captura su nombre.
@@L - **②** **Equipo:** marca, modelo, IMEI, accesorios que deja, estado físico y la falla.
@@L - **③** **Revisión rápida:** marca **Bien**, **Falla** o **No probado** en cada punto; queda constancia para la entrega.
@@L - **④** **Recibir equipo:** genera el folio **OS-…** que se le da al cliente.
8. **Toma fotos del equipo** en la misma orden (sección **Fotos del equipo**): golpes, rayones o la pantalla, antes de trabajarlo. Puedes subir hasta 8; en el celular hay un botón para **tomar la foto** y otro para **elegirla de la galería**. Se borran solas 90 días después de que la orden se entrega o cancela.

La recepción también funciona **sin conexión** en JSystem: el comprobante sale con un folio provisional y sin QR; el definitivo (OS-…) se le da cuando se envíe al servidor.

@@WEB web-recepcion.png | Recibir un equipo.@@
@@WL - **①** **Sucursal y cliente:** si ya es cliente, escribe su teléfono y pulsa **Buscar**; si es nuevo, captura sus datos.
@@WL - **②** **Buscar:** trae al cliente por su teléfono.
@@WL - **③** **El equipo:** marca, modelo, IMEI o serie, accesorios que deja y estado físico.

### Avisar al cliente por WhatsApp
En cualquier orden pulsa **Avisar por WhatsApp**. El sistema escribe el mensaje por ti y abre WhatsApp con el teléfono del cliente: solo revisa y pulsa **enviar**. Por omisión elige el aviso que corresponde al momento, o puedes escoger otro de la lista:
- **Equipo recibido:** con su folio, la fecha prometida y el enlace para seguir la reparación.
- **Cotización para autorizar:** el diagnóstico y el costo, pidiéndole que responda SÍ o NO.
- **Cambio de precio:** de cuánto a cuánto cambió, pidiendo su autorización.
- **Equipo listo:** cuánto queda por pagar y dónde recogerlo.
- **Esperando una refacción:** le explica que la reparación espera una pieza y que le avisarás cuando llegue.
- **No se pudo reparar:** le explica con el motivo que el equipo no tuvo reparación y que pase a recogerlo.
- **Recordatorio de recoger** y **Gracias y garantía** al entregar.

Cada aviso queda anotado en la **bitácora** de la orden (qué se avisó y quién lo hizo). El teléfono del cliente debe tener 10 dígitos; si no, corrígelo en **Clientes**. El cliente también puede seguir su reparación solo, con el QR del comprobante o en la página de seguimiento, con su folio y los últimos 4 dígitos de su teléfono.

**Qué ve el cliente en su seguimiento:** el avance (recibido, en reparación, listo, entregado), las fechas, el total, su anticipo y lo que le falta por pagar, la falla que reportó y los accesorios que dejó, el **diagnóstico** del técnico, las **fotos** del equipo y el teléfono y domicilio de la sucursal (se capturan en **Configuración › Sucursales**). No ve el nombre de los empleados, el código de desbloqueo, las refacciones, los costos ni las observaciones internas. Como el diagnóstico y las fotos **los ve el cliente**, hay que escribirlos y tomarlas pensando en eso. Si alguien falla **10 veces** con el mismo folio, la consulta de ese folio se bloquea durante una hora.

### Autorización del cliente al precio
Para que no haya sorpresas al cobrar, el costo se **cotiza y el cliente lo autoriza**:
1. El técnico revisa el equipo, agrega los servicios y refacciones con su precio y pulsa **Pedir autorización**. La orden queda «Esperando la respuesta del cliente».
2. En la tienda se le avisa al cliente (WhatsApp o llamada). Cuando responde, se pulsa **Respuesta del cliente**, se marca si **autorizó** o **no**, **cómo** lo dijo (en persona, llamada, WhatsApp) y, si quieres, una nota. Queda registrado quién lo anotó y cuándo.
3. Mientras falte la autorización, **no se puede marcar la orden como lista ni entregarla**. Si el cliente no autoriza, se cancela la orden o se cambia la cotización y se vuelve a pedir.
4. Si **después de autorizado** se agrega o quita un servicio y el total cambia, la autorización **vuelve a quedar pendiente** y el sistema avisa en la tienda («cambió el precio de $A a $B»): hay que avisarle al cliente del cambio y registrar su respuesta.

@@WEB web-orden-detalle.png | El detalle de una orden en reparación.@@
@@WL - **①** **Los importes:** el total, los anticipos y lo que falta por cobrar.
@@WL - **②** **Autorización del cliente:** si ya autorizó el costo, quién lo registró y cuándo.
@@WL - **③** **Avisar al cliente:** abre WhatsApp con el mensaje ya escrito, o imprime el comprobante.

@@WEB web-orden-detalle2.png | Más abajo: lo cotizado y los datos de la orden.@@
@@WL - **①** **Servicios y refacciones:** cada renglón con su precio, el total y el botón **Agregar servicio o refacción**. Con la ✕ se quita un renglón.

### El camino de un equipo
1. La **sucursal** recibe el equipo, lo registra y, si el cliente decide dejar un **anticipo**, lo cobra ahí mismo.
2. La sucursal **manda el equipo al taller**; el técnico lo registra con **Recibir en el taller**.
3. En el **taller** se diagnostica, se cotiza y se cambia la pieza que haga falta.
4. Al terminar (**Marcar lista**), el equipo **regresa a la sucursal que lo mandó**. En cuanto llega, la sucursal pulsa **Regresó a la tienda**: hasta entonces la orden aparece como «Lista · en el taller», **no se puede cobrar** y el sistema **no deja avisar al cliente** que ya puede recogerlo.
5. La **sucursal cobra** el saldo y lo **entrega** al cliente.
Si el equipo se repara en la misma sucursal que lo recibió, no hay viaje y este paso no aparece.

### En el taller
Los técnicos trabajan en un solo taller y atienden las órdenes de **todas las tiendas**.
1. Un técnico **recibe en el taller** una orden libre (el equipo ya llegó de la tienda) o el técnico encargado se la **asigna**.
2. **Iniciar reparación** cambia la orden a «En reparación».
3. Agrega **renglones** (refacciones y servicios con su precio) y **observaciones**, que quedan en el historial. El **técnico encargado** ve el **costo** de cada refacción; los demás ven solo el precio. Las **refacciones salen del inventario del taller** (la sucursal del técnico), no del de la sucursal que recibió el equipo; cada renglón dice de dónde sale. En el detalle de la orden (también en la **web**) están **Agregar servicio o refacción** (del inventario del taller, o una **pieza comprada** para esa orden), la ✕ para quitar un renglón, **Escribir diagnóstico**, **Asignar técnico** y **Reabrir reparación**.
4. **Pedir autorización** al cliente cuando el costo esté listo (ver arriba).
5. **Marcar lista** avisa a la sucursal que el equipo ya está listo en el taller y debe regresar. El botón **no se puede pulsar mientras la orden no tenga servicios ni refacciones**: agrega al menos un renglón. Si hace falta corregir algo, **Reabrir** (el equipo vuelve a quedar en reparación).

@@IMG orden-detalle.png | El detalle de una orden en reparación (con doble clic en la lista).@@
@@L - **①** **El folio, el equipo y su estado,** el cliente y el camino del equipo: quién recibe, quién repara y quién cobra.
@@L - **②** **Autorización del cliente:** si ya autorizó el costo, quién lo registró y cuándo.
@@L - **③** **Equipo y falla:** IMEI, accesorios que dejó, estado físico, la falla, el diagnóstico y las fechas de ingreso y entrega.
@@L - **④** **Revisión al recibir:** lo que se probó al recibirlo y el código de desbloqueo (con **Mostrar**).
@@L - **⑤** **Servicios y refacciones:** lo cotizado, con el total, los anticipos y lo que falta por cobrar. El técnico encargado y quien ve costos también ven el costo de cada refacción.
@@L - **⑥** **Anticipos** que dejó el cliente.
@@L - **⑦** **Acciones:** **Marcar lista**, **Editar / diagnóstico**, **Esperar refacción**, **No quedó**, **Agregar observación**, **Anticipo**, **Avisar por WhatsApp** y más. Cambian según el estado de la orden.

@@WEB web-taller.png | El taller: órdenes abiertas.@@
@@WL - **①** **Una orden:** su folio, el equipo, el cliente, su estado y el técnico. Tócala para trabajarla.

### Cuando falta una refacción
Si la reparación no puede seguir porque hay que esperar una pieza, pulsa **Esperar refacción** y escribe cuál es (por ejemplo, «pantalla original, llega el jueves»).
- La orden se ve como **Esperando refacción** en el taller y en las listas, y al cliente le aparece en su seguimiento que se espera una pieza. Desde **Avisar por WhatsApp** puedes mandarle el aviso ya escrito.
- Mientras espera, no se puede iniciar ni marcar lista.
- Cuando llega la pieza, pulsa **Llegó la refacción**: la reparación continúa. El sistema anota cuánto esperó para **no contarlo como tardanza del taller** en el reporte.

### Cuando la reparación no queda
Si el técnico revisa el equipo y la reparación **no es posible** (no se consigue la pieza, daño en la placa, humedad, no conviene repararlo, el cliente desistió…), pulsa **No quedó**, elige el **motivo** de la lista y, si quiere, cuenta qué pasó (si elige «otro motivo», es obligatorio). Solo se puede reportar mientras la orden está recibida o en reparación.
- La orden pasa a **Sin reparación** (aparece en rojo en las listas): el equipo regresa a la sucursal igual que uno reparado, la sucursal recibe un aviso con el motivo y todo queda en la bitácora.
- Al llegar a la tienda se pulsa **Regresó a la tienda**. Desde **Avisar por WhatsApp** se manda al cliente el aviso **No se pudo reparar**, ya escrito con el motivo.
- Para devolverle el equipo **sin cobrar**, pulsa **Solo entregar**: la orden queda como «Entregada sin reparar» y **no se genera ninguna venta** (una venta en $0 solo ensucia los reportes). Si la orden tiene un anticipo, el de **efectivo** se devuelve en ese momento de la caja (que debe estar **abierta**); uno con tarjeta o transferencia se devuelve por el mismo medio. Si se acuerda cobrar algo (por ejemplo la revisión), déjalo como renglón y usa **Entregar y cobrar**.
- Si fue un error, **Reabrir** deja la orden otra vez en reparación y borra el reporte.
- El **reporte de tiempos del taller** cuenta cuántas **no quedaron** y por qué motivo.

### Ver las órdenes de todas las sucursales
El **administrador** ve por omisión las órdenes de **todas las sucursales**; con el selector de sucursal puede quedarse con una sola. Para ver, por ejemplo, **lo que se recibió hoy**, deja el estado en **Todas** y elige **Recibidas hoy** en el filtro de fecha (también hay **Últimos 7 días** y **Este mes**). Cada orden indica en qué sucursal se recibió.

@@WEB web-por-recoger.png | Equipos por recoger. La tabla se desliza hacia un lado.@@
@@WL - **①** **La lista:** folio, cliente, equipo, días sin recoger, último recordatorio y lo que falta por pagar, con el botón **Avisar** o **Recordar** por WhatsApp.

### Equipos listos que nadie recoge
Entra a **{por_recoger}**: muestra las reparaciones **listas que esperan al cliente**, las más viejas primero, con **dónde está** el equipo (en el taller o ya en la tienda), los **días sin recoger** (cuentan desde que regresó a la tienda), cuándo fue el último recordatorio y cuánto queda por pagar. Con **Avisar / recordar por WhatsApp** mandas el mensaje ya escrito.
- A los **7 días** conviene recordárselo al cliente; a los **30 días** vence el plazo que dice su comprobante.
- Cada mañana el sistema avisa a cada sucursal (en sus avisos) cuántos equipos llevan una semana o más sin recogerse y a quién todavía no se le ha recordado. **No manda nada al cliente por sí solo**: el aviso siempre lo envía una persona.

### Reporte de tiempos del taller
{reporte_entrada} (para administradores, encargados y el técnico encargado) muestra, del periodo que elijas (por omisión los últimos 30 días): equipos recibidos y entregados, el **tiempo promedio de taller**, cuántos quedaron **listos a tiempo** según la fecha prometida, las reparaciones **retrasadas** (con cuántas horas), el desempeño **por técnico** y los equipos que esperan en la tienda. El tiempo de taller no cuenta las horas que estuvo detenida esperando una refacción.

### Entregar al cliente
1. En la tienda, abre la orden **Lista** (con el equipo ya de regreso: **Regresó a la tienda**) y pulsa **Entregar y cobrar**.
2. El sistema calcula el total, **descuenta el anticipo** y cobra la diferencia. Se genera la venta y su ticket.
3. La venta es de la **sucursal que cobra**, pero las refacciones se descuentan del **inventario del taller**, que es donde estaban.

### Garantía de la reparación
1. El técnico abre la orden y pulsa **Agregar garantía**.
2. Elige **cuánto dura**: **7 días**, **15 días** o **1 mes**; para otro plazo toca **Otro** y escribe los días. Verás en el momento cuándo vencería.
3. Si quieres, escribe una **nota** de qué cubre y qué no, o toca una de las sugeridas. **La ve el cliente.**
4. Pulsa **Guardar garantía**.

- La garantía **empieza a contar el día que se entrega** el equipo. **No se pone sola:** el equipo solo lleva garantía si se la asignas en su orden.
- Con el equipo ya entregado puedes **imprimir el comprobante de garantía** desde la orden. El cliente ve la fecha y la nota en su seguimiento.
- Solo la asignan el **técnico de la orden**, el **técnico encargado** o un **administrador**. El personal de la tienda la ve y la imprime, pero no la pone ni la cambia. Una garantía que el cliente **ya se llevó** solo la cambian o la quitan un **administrador** o el **técnico encargado**.
- Las órdenes canceladas y las que **no quedaron** no llevan garantía.
- Al **recibir un equipo**, si ese teléfono o ese IMEI tienen una reparación todavía en garantía, aparece un **aviso amarillo** con la orden anterior.

### Historial de reparaciones
El **administrador** y el **técnico encargado** ven las órdenes de todas las sucursales, incluidas las entregadas y las canceladas. {historial}

### Cancelar una orden
Una orden se puede **cancelar** antes de entregarse (en JSystem), escribiendo el motivo. Si el cliente había dejado **anticipo**, hay que elegir qué pasa con ese dinero; ninguna opción viene marcada:
- **Devolver el anticipo al cliente:** el efectivo sale de la caja en ese momento, así que la caja debe estar **abierta**. Lo pagado con tarjeta o transferencia se devuelve por el mismo medio, y a los administradores les llega un aviso para que no se olvide.
- **Se queda como cargo por revisión:** no se devuelve; se registra una venta de **Revisión y diagnóstico** por el monto del anticipo, que cuenta como ingreso en las ventas y en las finanzas del taller. No entra dinero nuevo al cajón, pero la caja debe estar **abierta**. No cambies el nombre de ese servicio en el catálogo: el sistema lo busca así.
{consultar}"""
ORDENES_JS = ORDENES.format(entrada="Órdenes de Servicio", consultar="", por_recoger="Órdenes de Servicio → Por recoger", reporte_entrada="El botón **Reporte de tiempos** de Órdenes de Servicio",
    historial="Escribe en el buscador el folio, el cliente, el teléfono, el equipo o el IMEI: aunque el filtro diga **Abiertas**, al buscar salen todas. El filtro **En garantía** muestra las que siguen vigentes.")
ORDENES_WEB = ORDENES.format(entrada="Recibir equipo", por_recoger="Equipos por recoger", reporte_entrada="**Reporte del taller**",
    historial="Entra a **Consultar orden** (en el taller, botón **Historial**), escribe lo que sepas de la orden o toca **Entregadas**, **En garantía** o **Canceladas**.", consultar="""
### Consultar una orden
**Consultar orden** busca por folio, cliente, teléfono, equipo o IMEI, o muestra las más recientes, para decirle al cliente en qué va su equipo.
""")

# ───────────────────────────── Corte de Servicios ─────────────────────────────
SERV = """## Corte de Servicios

Los **saldos (recargas), pagos de servicios, pines y pagos de PayJoy** se operan en los sistemas de los proveedores: no pasan por las ventas ni por la caja. Este corte sirve para saber **cuánto se vende** en cada servicio y **cuánto te queda de ganancia**, por día, por sucursal y mes con mes.

### Hacer el corte del día
1. El **encargado** abre **Corte de servicios**{dia}.
2. Captura, por cada servicio, cuántas **operaciones** hizo y el **importe** vendido. La **ganancia se calcula sola**.{flechas}
3. Pulsa **Guardar corte**. Puedes corregirlo mientras no esté confirmado.
4. Un **administrador** lo compara con los reportes del proveedor, {confirmar}. Si hay diferencias, debe escribir un comentario.
5. Si hay que cambiar algo ya confirmado, un administrador usa **Reabrir para corregir**.

@@IMG servicios.png | El corte de servicios del día, ya capturado.@@
@@L - **①** **Pestañas:** el corte del día y el historial con el resumen.
@@L - **②** **Sucursal y día:** el administrador puede capturar o revisar el de cualquier sucursal.
@@L - **③** **Estado del corte:** quién lo capturó. Mientras no esté confirmado puedes corregirlo; ya confirmado, solo un administrador lo reabre.
@@L - **④** **Operaciones e importe** de cada servicio: es lo único que se captura.
@@L - **⑤** **Comisión y ganancia:** se calculan solas.
@@L - **⑥** **Los totales del día:** lo vendido, las comisiones cobradas y la ganancia.
@@L - **⑦** **Guardar corte.**
@@L - **⑧** **Servicios y comisiones** (administrador): da de alta los servicios y define cómo se gana con cada uno.

@@WEB web-servicios.png | El corte de servicios del día.@@
@@WL - **①** **Servicios** (administrador): da de alta los servicios y cómo se gana con cada uno.
@@WL - **②** **Sucursal y día** del corte.
@@WL - **③** **El corte:** por cada servicio, las operaciones y el importe vendido; la ganancia se calcula sola.

### Cómo se calcula la ganancia
- **Servicel** y **Tae Recargas**: un **porcentaje de lo vendido** (8.1 % y 7.6 %). Si vendes $10,000 en Servicel, ganas $810.
- **Pagos de servicios**: se cobran **$15 al cliente** y el proveedor cobra **$4** por operación; quedan **$11** por cada pago.
- **Pagos PayJoy**: solo se cuentan los **clientes que pagaron**. La comisión de PayJoy llega por separado y no se calcula aquí; si quieres, anota el importe recibido.

### Cuánto se vende y cuánto queda
{resumen}

@@IMG servicios-historial.png | El historial y el resumen del período.@@
@@L - **①** **Resumen del período:** lo vendido, la ganancia, los cortes, los que faltan por confirmar y los que tienen diferencias.
@@L - **②** **Sucursal y período** que se consultan.
@@L - **③** **Los cortes:** con doble clic se abre uno para ver el detalle, confirmarlo o reabrirlo.
@@L - **④** **Estado:** **Capturado** (falta confirmar) o **Confirmado**.
@@L - **⑤** **Por servicio:** más abajo, el resumen por sucursal y mes con mes.

@@IMG servicios-detalle.png | El detalle de un corte por confirmar.@@
@@L - **①** **El corte:** fecha, sucursal, estado y quién lo capturó.
@@L - **②** **Por servicio:** operaciones, importe, comisión y ganancia. Al confirmar se agregan lo que dice el proveedor y la diferencia.
@@L - **③** **Los totales** del corte.
@@L - **④** **Confirmar con los reportes** (administrador): compara contra los reportes del proveedor; si hay diferencias, pide un comentario.

El administrador da de alta los servicios y define cómo se gana con cada uno (porcentaje, comisión al cliente, lo que cobra el proveedor, o si solo se cuentan las operaciones) en **{donde}**. Un cambio aplica a los cortes nuevos; los ya capturados conservan lo que valía cuando se capturaron.{offline}
"""
SERV_JS = SERV.format(
    dia="",
    flechas=" Con las flechas **↑ ↓ ← →** (o **Enter**) pasas de un campo a otro, como en Excel.",
    confirmar="y pulsa **Confirmar con los reportes**",
    resumen="**Historial y resumen** muestra los cortes anteriores y, del periodo que elijas, **lo vendido y la ganancia** por servicio, por sucursal y **mes con mes** (últimos 6 meses). Lo de PayJoy aparece en su renglón, pero no suma a lo vendido.",
    donde="Servicios y comisiones",
    offline=" El corte también se puede capturar **sin conexión**.")
SERV_WEB = SERV.format(
    dia=", elige el **día** (y la sucursal, si es administrador)",
    flechas="",
    confirmar="escribe el importe de cada uno y pulsa **Confirmar corte**",
    resumen="Debajo del corte está el resumen del periodo (este mes, el mes pasado, los últimos 30 días o este año): **lo vendido y la ganancia** por servicio, por sucursal (administrador) y **mes con mes**. Lo de PayJoy aparece en su renglón, pero no suma a lo vendido.",
    donde="Servicios",
    offline=" Para capturar el corte **sin conexión**, usa JSystem.")

# ───────────────────────────── Compras ─────────────────────────────
COMPRAS = """## Compras y Proveedores

### Proveedores
El directorio de los proveedores con los que se trabaja (**Nuevo proveedor**, editar). Los productos se registran con su proveedor.

### Compras y cuentas por pagar
Registra lo que se le **debe** a un proveedor por una compra. {donde}
1. Pulsa **Registrar compra**: elige el proveedor, escribe el **monto total** y la sucursal. Si quieres, anota el folio de su factura y la fecha de vencimiento (si no la pones, se calcula con los días de crédito del proveedor). **No hace falta capturar los productos**: la mercancía se ingresa en **Inventario** o **Equipos**, donde queda registrado el proveedor, la fecha y la hora.
2. En la lista ves lo que se debe y los **días** que faltan (en rojo si ya venció). Abre una compra para **registrar pagos**, parciales o totales; el saldo baja con cada pago.
3. {pago}

@@WEB web-compras.png | Las compras y lo que se debe a proveedores.@@
@@WL - **①** **Registrar compra:** da de alta una compra a un proveedor.
@@WL - **②** **Una compra:** proveedor, sucursal, folio, vencimiento y saldo; en rojo las vencidas. Tócala para ver el detalle.

@@WEB web-compra-detalle.png | El detalle de una compra: aquí se registran los pagos.@@
@@WL - **①** **Monto total, pagado y saldo.**
@@WL - **②** **Información de la compra:** sucursal, folio del proveedor, fechas y notas.
@@WL - **③** **Registrar pago:** monto, método y, si es en efectivo, de qué caja sale.

Esta sección la usan encargados y administradores.
{catalogos}"""
COMPRAS_JS = COMPRAS.format(
    donde="Está en **Finanzas › Compras**.",
    pago="Un pago en **efectivo** sale de la caja que elijas (por omisión, la principal de la sucursal); con tarjeta o transferencia no toca la caja.",
    catalogos="""
@@IMG compras.png | Las compras y lo que se debe a proveedores.@@
@@L - **①** **Registrar compra:** da de alta una compra a un proveedor.
@@L - **②** **Solo con saldo:** muestra únicamente las que todavía se deben.
@@L - **③** **La lista:** proveedor, sucursal, folio, fecha de vencimiento, días, total y saldo.
@@L - **④** **Estado:** en rojo **Vencida**, en ámbar **Por pagar**.
@@L - **⑤** **El ojo** abre el detalle para registrar un pago.

@@IMG compra-detalle.png | El detalle de una compra: se registran los pagos aquí.@@
@@L - **①** **Resumen:** monto total, pagado y saldo, con la fecha de vencimiento.
@@L - **②** **Registrar pago:** monto, método y, si es en efectivo, de qué caja sale.
@@L - **③** **Historial de pagos** de esa compra.


### Catálogos
En **Inventario › Catálogos** el administrador mantiene los **colores** (renombrar uno lo cambia en todos los artículos que lo llevan), las **secciones** de cada sucursal y las **descripciones** de cada categoría. No se puede eliminar lo que algún artículo usa.

### Categorías
En **Inventario › Categorías** el administrador ve el árbol completo: cada **categoría principal** con su tipo (celular, tablet, accesorio o servicio) y, debajo, sus subcategorías. Los botones de cada fila permiten **agregar una subcategoría**, **editar** o **eliminar** (solo si no tiene subcategorías ni artículos activos).
""")
COMPRAS_WEB = COMPRAS.format(
    donde="",
    pago="Se paga en efectivo o transferencia (y con tarjeta solo si el negocio la acepta). El historial de la compra muestra cada pago; un pago de caja se registra con el motivo «Pago a proveedor».",
    catalogos="")

# ───────────────────────────── Descuentos ─────────────────────────────
DESCUENTOS = """## Descuentos

El administrador define **reglas de descuento**. Cada regla puede limitarse a una **categoría** (una principal, que vale también para sus subcategorías, o solo una subcategoría), a un **tipo de producto**, a un **artículo específico** (un modelo de celular, un accesorio o un servicio) o a una **tienda**. También puede pedir un **monto mínimo** de compra, descontar un **porcentaje** o una **cantidad fija**, y valer solo ciertos **días de la semana** o entre dos **fechas**. El sistema las **aplica solo al cobrar**; el vendedor no captura descuentos a mano. Una regla se puede **activar o desactivar** sin borrarla.

{articulo}

@@IMG descuentos.png | La pantalla de descuentos con sus solicitudes, la promoción y las reglas.@@
@@L - **①** **Nueva regla:** crea una regla de descuento.
@@L - **②** **Solicitudes de descuento:** lo que piden vendedores y encargados desde el punto de venta, con su motivo.
@@L - **③** **Resolver:** ✓ aprueba, el lápiz aprueba con **otro monto** y la ✕ rechaza.
@@L - **④** **Promoción al vender un equipo:** un resumen de lo que se regala o se rebaja, y **Configurar** para cambiarlo.
@@L - **⑤** **Las reglas:** su descuento, a qué aplican (categoría o artículo, sucursal, monto mínimo y cuándo) y si están activas.
@@L - **⑥** **Acciones:** editar, activar o desactivar (el candado) y ver el historial de cambios.

@@WEB web-descuentos.png | Los descuentos.@@
@@WL - **①** **Nueva regla.**
@@WL - **②** **Solicitudes de descuento:** **Aprobar**, **Otro monto** o **Rechazar**.
@@WL - **③** **Configurar** la promoción al vender un equipo.

### Solicitudes de descuento (administrador)
Arriba de la pantalla aparecen las **solicitudes** que piden vendedores y encargados desde el punto de venta: sucursal, quién la pidió, el artículo, su precio, cuánto piden y el motivo. Puedes **aprobar** lo pedido, **aprobar con otro monto** o **rechazar** (con un motivo opcional). La lista se actualiza sola y también llega un aviso.

### Promoción al vender un equipo
Por cada equipo (celular o tablet) que se lleva el cliente, ciertos artículos (un **chip**, una **mica**, un **protector**) reciben descuento. En **Configurar** el administrador arma una lista de reglas; cada una dice:
- a qué **categoría** de artículos aplica (incluye sus subcategorías);
- un **rango de precio de lista** (por ejemplo, protectores de hasta $249), o sin rango;
- cuántas **piezas por cada equipo** reciben el descuento;
- el **descuento**: de regalo, un porcentaje, un monto en pesos o un precio final fijo;
- el **redondeo** del precio que queda (al peso o a múltiplos de $5 o $10, hacia arriba o hacia abajo).

Ejemplo: *protectores de hasta $249, 50 % de descuento, redondeado al peso hacia arriba* → un protector de $249 paga **$125** y uno de $199 paga **$100**. Mientras escribes la regla, el sistema te muestra cuánto pagaría un artículo del precio que quieras probar.

Las reglas se revisan **en orden** (con las flechas las subes o bajas): a cada pieza le toca la primera que le corresponde y todavía tiene cupo. Cada regla se puede **apagar** sin borrarla, y el interruptor **Promoción activa** apaga todas.

En el punto de venta se aplica sola: el renglón muestra **🎁 Promoción de equipo** con el precio ya rebajado. Si el cliente lleva más piezas de las que cubre la promoción, solo las primeras la reciben.{offline}
"""
DESCUENTOS_JS = DESCUENTOS.format(articulo="Para una regla de un artículo, en **Nueva regla** pulsa **Elegir artículo**, busca por nombre y elígelo; por omisión vale en **todas las sucursales y la bodega**. Para cambiar el **precio** de algo (no solo descontarlo), usa Inventario o Equipos: los precios son generales.", offline=" Funciona también sin conexión, con la última configuración descargada. Las tiendas con un JSystem anterior deben actualizarse antes de usar descuentos en porcentaje o con redondeo.")
DESCUENTOS_WEB = DESCUENTOS.format(articulo="Para una regla de un artículo, usa **Finanzas › Precios** (**Descuento o liquidación**); al editarla aquí sigue siendo de ese artículo. Para cambiar el **precio** de algo (no solo descontarlo), usa **Precios**: los precios son generales.", offline="")

# ───────────────────────────── Reportes ─────────────────────────────
FINANZAS_TALLER_JS = """## Finanzas del taller

Aquí está lo que antes se llevaba en la libreta cada mes: cuánto dejaron las reparaciones, cuánto se gastó, cuánto queda y cuánto le toca a cada técnico. **Solo lo ve la administración.** Se abre en **Finanzas del taller** y se elige el mes arriba. Casi todo se calcula solo con lo que ya se capturó; lo único que se captura aquí son los **gastos** y los **descuentos** de los técnicos.

### Qué muestra
- **Ventas de reparaciones:** lo cobrado en las órdenes **entregadas** ese mes (cuenta por la fecha de entrega), con las del mes anterior para comparar.
- **Inversión en piezas:** lo que costaron las refacciones usadas en esas órdenes.
- **Ganancia bruta:** ventas menos piezas.
- **Ganancia neta:** la ganancia bruta menos los gastos fijos (sueldos) y los operativos (renta, gasolina, herramienta…). Es la base de las comisiones.
- **Lo que dejó cada sucursal:** órdenes, ventas, piezas y ganancia de cada tienda que recibió reparaciones.

### Capturar un gasto
1. Pulsa **Capturar gasto**.
2. Escribe la **fecha**, el **concepto**, elige la **categoría** y el **monto**. La sucursal es opcional (si no eliges, es un gasto general).
3. Si es algo que se paga **cada mes** (la renta, el internet), marca **Se repite cada mes**: cuenta solo en todos los meses siguientes. Si un día deja de pagarse, edítalo y escribe en qué mes **deja de contar**.
4. Pulsa **Guardar gasto**. Para corregirlo o quitarlo, elígelo en la tabla y usa **Editar** o **Quitar**.

Los **sueldos** cuentan como gasto fijo; todo lo demás, como operativo. La **nómina de los técnicos que se paga desde el sistema** (Nómina) aparece sola en la tabla de gastos y no se vuelve a capturar. Esas filas no se editan aquí: si algo está mal, elige la fila y pulsa **Abrir Nómina** para corregirlo allá. La nómina del personal de las tiendas no entra en este reporte. Los sueldos que se pagan por fuera sí se capturan, con la categoría **Sueldos**.

### Comisiones de los técnicos
Cada técnico gana un **porcentaje de la ganancia neta** del mes (por ejemplo, el técnico encargado 10 % y los auxiliares 4 %).
1. Elige al técnico en la tabla y pulsa **Porcentaje** para fijar el suyo.
2. Para **descontarle** algo de su comisión (una cuenta pendiente, algo que compró), pulsa **Descuentos del mes**, escribe el concepto y el monto y pulsa **Agregar descuento**. Puedes quitar los que te equivoques.
3. La tabla muestra para cada uno la **comisión**, sus **descuentos** y **lo que se le paga**. Si los descuentos son mayores que la comisión, queda en rojo: es lo que el técnico todavía debe.

**Generado** es lo que dejaron las reparaciones de ese técnico (lo cobrado menos las piezas); sirve para ver cómo trabajan, pero la comisión no depende de él sino de la ganancia neta de todo el taller. Si el mes termina en pérdida, no hay comisión.

> El reporte se calcula en vivo: si corriges una venta, un gasto o un porcentaje, las cifras cambian al actualizar. Cambiar el porcentaje de un técnico afecta también a los meses pasados cuando los consultes.
"""

REPORTES_JS = """## Reportes

En JSystem hay una sola entrada en el menú, **Reportes**. Un administrador entra al **resumen de Gerencia** (con un botón **Historial de ventas** para ver cada ticket); un encargado entra a las **ventas de su tienda** por ticket y por artículo (y el administrador llega a ellas desde ese botón, y de vuelta con **Resumen de Gerencia**).

Casi todas las pestañas de **Reportes de Gerencia** traen **gráficas** (barras, líneas y pastel): pasa el cursor sobre una barra, un punto o una rebanada para ver la cifra completa.

### Reportes (ventas)
Abre las ventas **por ticket** (cada venta, para reimprimir o revisar) o **por artículo vendido**: cuántas piezas de cada artículo se vendieron y por cuánto, con **Resumen por artículo** y el desglose renglón por renglón (como en el sistema anterior). Elige el periodo y la sucursal (un encargado solo ve la suya) y se puede imprimir o exportar.

### Reportes de Gerencia
Para administradores (todas las sucursales o la que elijan). Arriba eliges el **periodo** (Hoy, 7 días, Este mes, Mes pasado o un rango de fechas) y la **sucursal**; cada pestaña responde con eso. **Historial de ventas** abre el detalle de cada ticket.

@@IMG reportes.png | El resumen de Gerencia, con sus gráficas.@@
@@L - **①** **El periodo:** elige las fechas o pulsa **Hoy**, **7 días**, **Este mes** o **Mes pasado**.
@@L - **②** **La sucursal:** una o todas.
@@L - **③** **Las pestañas:** cada una responde una pregunta distinta (resumen, resultados, ventas por día…).
@@L - **④** **Los números principales** del periodo.
@@L - **⑤** **Las gráficas:** pasa el cursor sobre una barra o una rebanada para ver la cifra completa.

| Pestaña | Para qué sirve |
|---|---|
| Resumen | Ventas, utilidad y margen; comparativo por sucursal, lo que más se vende y el valor del inventario, con gráficas |
| Estado de resultados | Ventas, devoluciones, costo, utilidad bruta, gastos (de caja y fijos) y utilidad neta, comparados con el periodo anterior |
| Ventas por día | Cuánto se vendió cada día, con gráfica (barras si son pocos días, líneas si es un mes o más) |
| Por categoría | Qué categorías venden más y cuánto dejan, con reparto en pastel y barras |
| Sin movimiento | Accesorios y refacciones con existencia que no se han vendido en los días que elijas, y el dinero que tienen parado |
| Equipos rezagados | Equipos que llevan mucho tiempo sin venderse, con su costo |
| Caja de todas las sucursales (administrador) | El efectivo y los movimientos de hoy de todas las cajas |

> Los **gastos** del estado de resultados son las **salidas de caja** del periodo, agrupadas por motivo (flete, papelería, nómina…), más los **gastos fijos** del mes (ver abajo). Los retiros del dueño, los traslados, los pagos a proveedores, los préstamos a empleados y la apertura y cierre de caja **no** cuentan como gasto. Es una guía para decidir, no un documento contable.

### Gastos fijos (renta, luz, internet…)
Son los gastos que se pagan **cada mes** sin importar lo que se venda. En **Reportes › Estado de resultados**, el botón **Gastos fijos** abre la lista donde el administrador los **agrega, edita o quita**:
- **Por sucursal:** el gasto pertenece a una sucursal (la renta de su local, su internet…). Cuenta en el estado de resultados de esa sucursal y en el de toda la empresa.
- **De la empresa (general):** gastos que no son de una sucursal (el contador, la renta de la oficina o del almacén). Cuentan **solo** cuando ves **Todas las sucursales**; al elegir una sucursal no se le cargan.
- **Cuánto cuenta:** cada gasto lleva su **monto de cada mes**, la fecha **desde** la que cuenta y, si dejó de pagarse, **hasta** cuándo. Si consultas un mes completo cuenta todo el monto; si consultas una parte del mes (por ejemplo 10 de 30 días), cuenta la parte proporcional a sus días. Así puedes ver la utilidad real de cualquier periodo.
- **Si cambia el precio** (la renta subió): ponle «Hasta» al gasto anterior y agrega uno nuevo desde esa fecha, para que los meses pasados no cambien. Si **quitas** un gasto, desaparece también de los meses pasados.
- **Sin duplicar:** si un gasto ya lo pagas con efectivo de caja, no lo captures aquí: se contaría dos veces.
- Un encargado con permiso de reportes solo ve y maneja los gastos de **su** sucursal.
"""
REPORTES_WEB = """## Reportes

**Ventas** es para encargados (su tienda) y administradores. Los demás reportes (Resultados, Gerencial, Rezagados y Caja) son **solo para administradores**.

| Reporte | Para qué sirve |
|---|---|
| Ventas | Lo vendido hoy, en 7 días o en el mes, con el detalle de cada venta |
| Resultados | Estado de resultados, ventas por día, ventas por categoría y artículos sin movimiento |
| Gerencial | Comparativo de ventas y utilidad entre sucursales, lo más vendido y el valor del inventario |
| Rezagados | Equipos que llevan mucho tiempo sin venderse |
| Caja (administrador) | El saldo y los movimientos de hoy de todas las cajas |

@@WEB web-reportes.png | Reportes de ventas.@@
@@WL - **①** **El tipo de reporte:** Ventas, Resultados, Gerencial, Rezagados y Caja.
@@WL - **②** **Sucursal** (administrador).
@@WL - **③** **Período:** hoy, 7 días o este mes.

### Resultados
Elige la **sucursal** (si eres administrador) y el **periodo** (Hoy, Ayer, 7 días, Este mes, Mes pasado u otras fechas).
- **Estado de resultados**: ventas, menos devoluciones, menos el costo de lo vendido, igual a la **utilidad bruta**; menos los **gastos** (los de caja y los **gastos fijos** del mes), igual a la **utilidad neta**. Se compara con el periodo anterior. El botón **Gastos fijos** abre la pantalla donde el administrador agrega, edita o quita la renta, la luz, el internet… de cada sucursal y los generales de la empresa (que cuentan al ver todas las sucursales).
- **Por día**: cuánto se vendió cada día, con gráfica.
- **Por categoría**: qué categorías venden más y cuánto dejan.
- **Sin movimiento**: accesorios y refacciones con existencia que no se han vendido en los días que elijas, y el dinero que tienen parado.
- Cada vista tiene **Descargar para Excel**.

> Los **gastos** son las **salidas de caja** del periodo, agrupadas por motivo (flete, papelería, nómina…), más los **gastos fijos** del mes (renta, luz, internet…: cada uno cuenta la parte que le toca al periodo). Los retiros del dueño, los traslados, los pagos a proveedores, los préstamos a empleados y la apertura y cierre de caja **no** cuentan como gasto. Es una guía para decidir, no un documento contable.
"""

# ───────────────────────────── Tareas ─────────────────────────────
TAREAS = """## Tareas

Lo que le toca hacer a cada persona en el día, en el orden en que se hace: **apertura**, **durante el día** y **cierre**. Cada día el sistema crea las actividades de cada tienda a partir de las **rutinas** que arma el administrador, y el personal las marca como hechas (con una nota y, si la actividad lo pide, una **foto** de evidencia). Además, el encargado y el administrador pueden asignar **tareas puntuales** (algo suelto, con fecha límite, para una persona) y **revisar** lo que se hizo. Ven cómo va todo el equipo y cuánto se cumplió.

### Qué ve cada quien
- **Todos** ven **Mis tareas**: las actividades de su puesto (encargado, apoyo o técnico), las que son de cualquiera de la tienda y las tareas puntuales que les asignaron.
- **Encargado y administrador** ven además **Tareas del equipo** y **Cumplimiento**, y **asignan y revisan** tareas. El encargado, solo de su tienda; el administrador, de todas.
- **El administrador** arma las **Rutinas**.

### Marcar mis tareas
1. Entra a **Tareas** (grupo **Tareas** del menú). Se muestran las de hoy en la sucursal en la que trabajas.
2. Cada actividad tiene una casilla. Si quieres dejar una **nota** (por ejemplo «faltaban 3 cables»), escríbela antes de marcarla.
3. Marca la casilla. Queda guardado quién la hizo y a qué hora. Si otra persona ya la había hecho, el sistema te dice quién fue.
4. Si la actividad dice **Se revisa**, queda **esperando revisión** hasta que el encargado la apruebe. Si la **regresa**, vuelve a quedar pendiente con lo que te dijo, en rojo, para que la hagas de nuevo.
5. Si la actividad dice **Pide foto**, toma o elige una foto con el botón **Foto** (en el celular abre la cámara) **antes** de marcarla; puedes agregar hasta 3. Con **Ver fotos** las revisas y, mientras la tarea siga abierta, quitas las que no sirvan.
6. Si te equivocas, pulsa **Deshacer** (solo el mismo día, y solo quien la marcó o el encargado). Una tarea ya aprobada no se deshace.

@@IMG tareas.png | Mis tareas del día: arriba las puntuales y abajo las de la rutina.@@
@@L - **①** **Pestañas:** Mis tareas, Tareas del equipo, Cumplimiento y Rutinas; solo salen las que tu rol puede usar.
@@L - **②** **Avance del día:** cuántas llevas hechas y, en rojo, cuántas están atrasadas.
@@L - **③** **Una tarea puntual pendiente:** dice para cuándo es (**Para el 27 de nov antes de 15:00**), si **Se revisa** y si **Pide foto**. Antes de marcarla sube la foto con **Foto**; también puedes escribir una nota.
@@L - **④** **Una tarea esperando revisión:** el reloj dice que ya la hiciste y falta que la aprueben. **Ver fotos** muestra las que subiste y **Deshacer** la regresa a pendiente.
@@L - **⑤** **Una tarea que te regresaron:** en rojo, lo que falta o hay que corregir. Puedes **Agregar otra foto** y volver a marcarla.

@@WEB web-tareas.png | Mis tareas en el celular.@@
@@WL - **①** **Una tarea puntual que pide foto:** el botón **Foto** abre la cámara del celular; hasta que subas la foto no deja marcarla.
@@WL - **②** **Una tarea esperando revisión:** ya la hiciste; falta que la aprueben. **Ver fotos** muestra la evidencia.
@@WL - **③** **Una tarea que te regresaron:** en rojo, lo que hay que corregir; puedes agregar otra foto y marcarla de nuevo.

### Tareas puntuales (encargado y administrador)
Una tarea puntual es algo que no es de todos los días: «llamar al cliente de la orden OS-0231», «contar los cables». Se asigna a una persona, a todo un puesto o a cualquiera de la tienda, con **fecha límite** (y hora, si quieres). Si no se hace a tiempo se ve **atrasada** y, aun así, se puede hacer después.
1. Entra a **Tareas › Tareas del equipo**, elige la sucursal y pulsa **Nueva tarea**.
2. Escribe **qué hay que hacer** y un detalle si hace falta.
3. Elige **para quién** es: una persona, todo un puesto o cualquiera de la tienda.
4. Pon la **fecha límite** (y la hora, si importa) y, si quieres, marca **Requiere que el encargado la revise** y **Pide una foto de evidencia**.
5. Guarda. A la persona le aparece en **Mis tareas** desde unos días antes de la fecha límite.
Mientras siga pendiente se puede **Editar** o **Quitar**; una tarea que ya se hizo no.

### Ver al equipo y revisar (encargado y administrador)
En **Tareas del equipo** eliges la sucursal y el día y ves todas las actividades, de cualquier puesto: quién hizo cada una, a qué hora y qué nota dejó. El día de hoy trae además lo que sigue abierto de días anteriores: lo que espera revisión y las tareas puntuales vencidas. Con **Deshacer la marca** corriges una que se marcó por error (solo las de hoy).

Para **revisar**, selecciona una tarea **por revisar**, mira las fotos con **Ver fotos** (la columna **Fotos** dice cuántas tiene, o **falta** si la pedía y no la tiene) y elige **Aprobar** o **Regresar**. Al regresarla escribes qué falta; la persona la ve en rojo y la hace de nuevo. Lo que hiciste tú lo revisa otra persona.

@@IMG tareas-equipo.png | Las tareas de toda la tienda en un día, con la que espera revisión seleccionada.@@
@@L - **①** **Sucursal y día:** el administrador elige cualquier tienda; el encargado, la suya. Puedes ver días anteriores.
@@L - **②** **Nueva tarea:** asigna una tarea puntual.
@@L - **③** **Resumen:** tareas del día, hechas, pendientes, por revisar y atrasadas.
@@L - **④** **La lista:** estado de cada actividad (**Por revisar** en azul), para quién es, quién la hizo, la hora y su nota. Las puntuales salen primero.
@@L - **⑤** **Acciones:** **Ver fotos** (la evidencia de la tarea seleccionada), **Aprobar** y **Regresar** (tareas por revisar), **Editar** y **Quitar** (tareas puntuales pendientes) y **Deshacer la marca**.

@@WEB web-tareas-equipo.png | Las tareas del equipo en el celular.@@
@@WL - **①** **Sucursal, día y Nueva tarea:** el administrador elige cualquier tienda; el encargado, la suya.
@@WL - **②** **Resumen:** tareas, hechas, pendientes, por revisar y atrasadas.

@@WEB web-tareas-revision.png | Revisar una tarea: aprobarla o regresarla.@@
@@WL - **①** **Una tarea por revisar:** su estado, para quién es, quién la hizo y la nota; **Ver fotos** abre la evidencia.
@@WL - **②** **Aprobar:** la da por buena.
@@WL - **③** **Regresar:** pide escribir qué falta; la tarea vuelve a quedar pendiente.

### Cumplimiento
Elige la sucursal (el administrador puede ver **todas**) y las fechas (hasta 3 meses). Verás, por sucursal, el **porcentaje de tareas hechas** y el de **hechas a tiempo**, cuántas quedaron **sin hacer**, cuántas **esperan revisión** y quién hizo cuántas. Una tarea por revisar ya cuenta como hecha.

@@IMG tareas-cumplimiento.png | El cumplimiento por sucursal y por persona.@@
@@L - **①** **Sucursal y fechas:** el rango máximo es de 3 meses.
@@L - **②** **Por sucursal:** tareas, hechas, a tiempo, no hechas, por revisar y los porcentajes.
@@L - **③** **Quién las hizo:** las tareas hechas por cada persona y cuántas fueron fuera de hora.

### Armar las rutinas (administrador)
1. Entra a **Tareas › Rutinas** y pulsa **Nueva actividad**.
2. Elige la **sucursal** (o **Todas las sucursales**), escribe **qué hay que hacer** y, si hace falta, un detalle.
3. Elige el **momento** (apertura, durante el día o cierre), a quién le toca (encargado, apoyo, técnico o cualquiera) y los **días** de la semana.
4. Si debe estar lista a cierta hora, pon la **hora límite**. Si lo que se hace debe revisarse, marca **Requiere que el encargado la revise**; si debe comprobarse con una foto, marca **Pide una foto de evidencia**. Guarda.
5. Con **Subir** y **Bajar** acomodas el orden dentro de su momento del día.

@@IMG tareas-rutinas.png | La lista de actividades de las rutinas.@@
@@L - **①** **Sucursal y Nueva actividad:** filtra la lista por tienda y agrega actividades.
@@L - **②** **Editar, Quitar, Subir y Bajar:** actúan sobre la actividad seleccionada.
@@L - **③** **La lista:** sucursal, momento, orden, a quién le toca, días y hora límite.
@@L - **④** **Revisión y Foto:** las actividades que hay que revisar y las que piden foto de evidencia.

@@WEB web-tareas-rutinas.png | Las rutinas en el celular.@@
@@WL - **①** **Sucursal y Nueva actividad:** filtra por tienda y agrega actividades.
@@WL - **②** **Cada actividad:** su momento, a quién le toca, los días, la hora límite y si se revisa o pide foto; con **Editar**, **▲**, **▼** y **Quitar**.

### Cosas que conviene saber
- Las actividades del día se crean solas: al abrir **Tareas** y cuando se enciende el servidor.
- Lo que cambias en una rutina aplica **desde hoy**; lo que ya se hizo no se toca. Al **quitar** una actividad se desactiva y conserva su historial.
- Las actividades de **Todas las sucursales** no se generan en el almacén; para él se arman actividades propias.
- Una actividad de rutina solo se marca **el mismo día**. Lo que quede sin hacer al terminar el día cuenta como **no hecha** en el cumplimiento. Una tarea puntual se puede hacer después de su fecha límite, pero cuenta como **fuera de hora**.
- Una actividad **sin hora límite** cuenta a tiempo si se hace ese día. Con hora límite, marcada después cuenta **fuera de hora**.
- Los porcentajes no cuentan las tareas de hoy que siguen abiertas: todavía hay tiempo.
- Las fotos se reducen solas antes de subirse (máximo 3 por tarea) y se guardan en la base de datos, así que viajan en los respaldos. Pasados unos **60 días** el sistema las borra para no llenar el servidor; la tarea y su historial se quedan.
- Una actividad que **pide foto** no se marca sin al menos una foto. Si la regresan, la foto anterior se conserva y puedes agregar otra.
- El administrador (root) puede cambiar quién ve, quién asigna y revisa y quién arma las tareas en **Permisos** (grupo **Tareas**).
"""

# ───────────────────────────── Empleados ─────────────────────────────
EMPLEADOS_JS = """## Empleados, nómina y comisiones

Sección de administración (los descansos también los ve el encargado).

### Empleados
Aquí se da de alta a quien va a usar el sistema: su **rol** y su contraseña (también se cambia aquí si la olvidó). **El empleado ya no trae tienda:** al **encargado oficial** lo designa la tienda (en **Configuración › Sucursales**, campo **Encargado oficial**: responde por el inventario y cobra la comisión), los **técnicos** trabajan en el **taller** (la sucursal marcada como taller) y los vendedores y administradores trabajan en la sucursal de la computadora donde inician sesión. En la lista, la columna **Sucursal** solo se llena para el encargado (su tienda) y el técnico (el taller). Los técnicos se marcan con su rol; uno de ellos puede ser el **técnico encargado**, que reparte las órdenes del taller.

@@IMG empleados.png | La lista de empleados.@@
@@L - **①** **Nuevo empleado:** da de alta a quien va a usar el sistema.
@@L - **②** **Filtros** por rol y por estado.
@@L - **③** **Rol:** Administrador, Encargado, Vendedor, Técnico (y Técnico encargado).
@@L - **④** **Sucursal:** solo se llena para el **encargado** (su tienda) y el **técnico** (el taller); el resto no tiene tienda fija.
@@L - **⑤** **Acciones:** ver el detalle, editar, desactivar e historial de cambios.

@@IMG empleado-form.png | El formulario de un empleado nuevo: ya no pide sucursal.@@
@@L - **①** **Rol:** de él dependen las pantallas que verá la persona.
@@L - **②** **Sucursal:** el formulario solo explica de dónde sale su tienda; no se elige aquí.
@@L - **③** **Crear empleado:** guarda el usuario con su contraseña.

### Nómina
1. **Abrir período**: elige desde, hasta y la fecha de pago. Cada empleado activo entra con su sueldo.
2. Abre la línea de cada empleado (doble clic) y agrega **percepciones** (bonos) o **deducciones** (faltas). El abono a un préstamo se descuenta solo.
3. Los **faltantes de caja** también se descuentan solos: el sistema agrega como deducción el faltante de cada corte cerrado en el período, a quien cerró el turno (si lo cerró un administrador, a quien lo abrió). **Traer faltantes de caja** los actualiza. Si quitas esa deducción, el faltante queda **perdonado**. Los sobrantes no se compensan.
4. **Pagar**: elige de qué caja sale el dinero y confirma.
5. Cuando todos estén pagados, **Cerrar período**. **Períodos anteriores** guarda el historial.

@@IMG nomina.png | La nómina del período abierto.@@
@@L - **①** **Traer faltantes de caja:** agrega como deducción el faltante de cada corte cerrado en el período.
@@L - **②** **Períodos anteriores:** el historial de períodos ya cerrados.
@@L - **③** **Cerrar período:** se activa cuando ya se pagó a todos.
@@L - **④** **Cada empleado** con lo que gana, lo que se le descuenta y su neto. Con doble clic se abre su línea.
@@L - **⑤** **El ojo** abre la línea del empleado para ver o cambiar sus conceptos.

@@IMG nomina-linea.png | La línea de un empleado: lo que gana, lo que se le descuenta y lo que se le paga.@@
@@L - **①** **Percepciones:** el sueldo y lo que se le suma.
@@L - **②** **Deducciones:** descuentos, como un faltante de caja o un préstamo.
@@L - **③** **Neto a pagar:** abajo está el botón para **pagarle** desde una caja.

### Comisiones
Elige el **mes**. **Encargados** muestra su comisión: un porcentaje de lo que **el propio encargado vendió y ya se cobró** en su sucursal (equipos, accesorios y servicios de la tienda, con los precios autorizados incluidos; no cuentan las ventas de otros vendedores, PayJoy, regalos, ni lo de reparaciones y órdenes de servicio). Una venta a crédito cuenta solo por lo abonado y, conforme el cliente liquida, suma en el mes en que se cobra. Las devoluciones se restan. **PayJoy** muestra la de cada equipo, para quien lo vendió. **Marcar pagada** la congela. **Tasas** cambia los porcentajes.

@@IMG comisiones.png | Las comisiones del mes.@@
@@L - **①** **Mes y año** que se consultan.
@@L - **②** **Tasas:** cambia el porcentaje de la comisión de los encargados y los de PayJoy.
@@L - **③** **Encargados (mensual):** su comisión sobre lo que él vendió y ya cobró en el mes.
@@L - **④** **Marcar pagada:** cuando ya se pagó, la comisión deja de recalcularse.
@@L - **⑤** **PayJoy (por equipo):** la comisión por los equipos a crédito vendidos.

### Descansos y préstamos
Cada empleado acumula días de descanso con un **máximo**; la lista avisa a quien lo excede. Por empleado puedes **registrar un descanso**, ver su historial y (administrador) **fijar su saldo inicial** o hacer un **ajuste**. Ahí mismo se otorga un **préstamo**: sale del efectivo de una caja, solo puede haber uno activo por empleado y se descuenta en la nómina.
@@IMG descansos.png | Los descansos del personal y su saldo.@@
@@L - **①** **Sucursal y fechas** de los descansos que quieres ver; pulsa **Buscar**.
@@L - **②** **Saldo por empleado:** lo acumulado contra el máximo; un saldo negativo es que tomó de más.
@@L - **③** **Acciones:** **+** registra un descanso, el lápiz abre su saldo (ajustes y saldo inicial) y el billete registra un préstamo.
@@L - **④** **Descansos tomados** en el rango de fechas.

"""
EMPLEADOS_WEB = """## Empleados, nómina y comisiones

Sección de administración (los descansos también los ve el encargado).

- **Empleados**: personal, sucursal y **rol**. Aquí se da de alta a quien va a usar el sistema y se cambia su contraseña si la olvidó. La tienda ya no se asigna por empleado: al encargado lo designa la tienda (Configuración › Sucursales) y los técnicos trabajan en el taller. Los técnicos se marcan con su rol; uno de ellos puede ser el **técnico encargado**, que reparte las órdenes del taller.
- **Nómina**: períodos de pago con las **percepciones** y **deducciones** de cada empleado y su pago. **Historial de nómina** guarda los períodos anteriores. Los **faltantes de caja** se descuentan solos: el sistema agrega como deducción el faltante de cada corte cerrado en el período, a quien cerró el turno. **Traer faltantes de caja** los actualiza. Si quitas esa deducción, el faltante queda **perdonado**. Los sobrantes no se compensan.
- **Comisiones**: comisiones por ventas del periodo y su pago.
- **Descansos**: descansos y vacaciones del personal, con su saldo.

@@WEB web-empleados.png | La lista de empleados.@@
@@WL - **①** **Nuevo empleado:** da de alta a quien va a usar el sistema.
@@WL - **②** **Buscador** por nombre o usuario.
@@WL - **③** **Un empleado:** su rol y su sucursal (solo el encargado y el técnico tienen una). Tócalo para ver su detalle.


@@WEB web-nomina.png | La nómina del período abierto.@@
@@WL - **①** **El período:** cuántos empleados hay, cuántos faltan por pagar y el total neto. **Cerrar período** se activa cuando ya se pagó a todos, y **Ver períodos anteriores** abre el historial.
@@WL - **②** **Traer faltantes de caja:** agrega como deducción el faltante de cada corte cerrado en el período.
@@WL - **③** **Cada empleado:** sus percepciones, deducciones y su neto. Tócalo para ver su línea.

@@WEB web-nomina-linea.png | La línea de un empleado.@@
@@WL - **①** **Percepciones:** el sueldo y lo que se le suma.
@@WL - **②** **Deducciones:** descuentos, como un faltante de caja o un préstamo.
@@WL - **③** **Neto a pagar:** de aquí se le paga desde una caja.

"""

# ───────────────────────────── Configuración (solo JSystem) ─────────────────────────────
CONFIG_JS = """## Configuración

Los datos de **esta computadora** (servidor, sucursal, impresoras) y del negocio. Se abre con el engrane de arriba a la derecha. Encargados y administradores pueden cambiarla. Al terminar pulsa **Guardar configuración**.

- **Este equipo:** la dirección del servidor y la **sucursal y caja** de esta computadora. Quien entra aquí trabaja con esa sucursal y esa caja; si es un **encargado** o un **vendedor** y la sucursal es una tienda, queda como **encargado de turno** de ella (en el almacén y en el taller nadie toma turno). Un técnico siempre trabaja en el taller. Una vez puesta, **la sucursal y la caja del equipo solo las cambia un administrador**. También ahí, en **Apariencia**, se elige la **gama de colores del tema oscuro**.
- **Ticket e impresora:** la impresora de tickets y el texto del ticket.
- **Etiquetas:** la impresora y el tamaño de las etiquetas con código de barras (ver abajo).
- **Negocio** (administrador): logo, datos del negocio, pie del ticket, plazo de **devoluciones** y **formas de pago** (por ejemplo, habilitar la tarjeta).
- **Sucursales:** nombre, domicilio y teléfono que salen en el ticket de cada sucursal, el **encargado oficial** (responde por el inventario y cobra la comisión de la tienda; se elige entre los empleados con rol «Encargado de tienda»; quien deja de serlo ya no tiene tienda) y si es el **taller** de los técnicos (solo uno). Solo un administrador los cambia.

@@IMG sucursales.png | Los datos de una sucursal: aquí se elige a su encargado y si es el taller.@@
@@L - **①** **Encargado actual:** se elige entre los empleados con rol «Encargado de tienda». Quien deja de serlo ya no tiene tienda.
@@L - **②** **Es el taller:** marca la sucursal donde trabajan los técnicos (solo una).
- **Sistema:** versión del programa y datos para soporte. El administrador ve además **Computadoras con JSystem**: cada computadora con su última sesión, su **versión** y si está **al día**, con la actualización **descargada** (falta cerrar el programa), **desactualizada**, con **error** o **sin reportar** (más de un día). Cada computadora reporta sola cada pocos minutos con la sesión abierta; si alguna aparece mal, ábrela y pulsa **Buscar actualizaciones**. Aquí también está **Actualizaciones**: el programa se actualiza solo (revisa al abrirse y cada 4 horas, baja la versión nueva y la instala **al cerrar** el programa). Si quieres instalarla de inmediato, pulsa **Buscar actualizaciones** y luego **Cerrar e instalar la actualización**; el programa se vuelve a abrir solo.

@@IMG config-equipo.png | Configuración › Este equipo.@@
@@L - **①** **Las pestañas** de la configuración.
@@L - **②** **Servidor:** la dirección del sistema; **Probar conexión** comprueba que responda.
@@L - **③** **Sucursal y caja de esta computadora.**
@@L - **④** **Nombre del equipo:** así aparece en la lista de computadoras de la pestaña Sistema.
@@L - **⑤** **Guardar configuración:** aplica lo que cambiaste en cualquier pestaña.

@@IMG config-ticket.png | Configuración › Ticket e impresora.@@
@@L - **①** **Impresora de tickets.**
@@L - **②** **Ancho del papel, ancho de impresión y copias.** Si el ticket sale cortado del lado derecho, baja el ancho de impresión.
@@L - **③** **Logo:** si el ticket lleva el logo del negocio y de qué tamaño.
@@L - **④** **Imprimir el ticket automáticamente** al terminar cada venta.
@@L - **⑤** **Imprimir ticket de prueba:** con lo que ves en pantalla, aunque no hayas guardado.
@@L - **⑥** **Guardar configuración.**

@@IMG config-negocio.png | Configuración › Negocio (administrador).@@
@@L - **①** **Logo del negocio:** el que sale en los tickets y en el programa.
@@L - **②** **Datos del negocio:** nombre comercial, razón social, RFC, correo y sitio web.
@@L - **③** **Pie y leyenda del ticket.** Más abajo, el plazo de devoluciones y las formas de pago.

@@IMG config-sucursales.png | Configuración › Sucursales.@@
@@L - **①** **La lista** de sucursales con su domicilio y teléfono.
@@L - **②** **Encargado actual** de cada una.
@@L - **③** **El lápiz** edita sus datos, su encargado y si es el taller.
@@L - **④** **Nota:** estos datos salen en el ticket de cada sucursal.

@@IMG config-sistema.png | Configuración › Sistema.@@
@@L - **①** **Versión** del programa de esta computadora.
@@L - **②** **Buscar actualizaciones:** revisa si hay una versión nueva; el programa también lo hace solo.
@@L - **③** **Computadoras con JSystem** (administrador): cada una con su último usuario y versión.
@@L - **④** **Estado:** al día, descargada (falta cerrar el programa), desactualizada o con error.

### Respaldo y limpieza automáticos (los hace el servidor)
- **Respaldo diario:** cada noche a las 11:30 pm el servidor guarda una copia completa de la base de datos en dos discos. Se conservan las últimas 14 copias y una por mes. Si falla, llega un aviso a los administradores. Como el servidor se apaga a medianoche, si al encenderlo en la mañana no hay un respaldo de las últimas 26 horas, lo hace solo a los pocos minutos.
- **Limpieza:** cada noche, después del respaldo, se borran las sesiones de entrada de más de 30 días, los avisos ya leídos de más de 90 días y el historial de cambios del catálogo de más de 24 meses. Las ventas, la caja, las compras y la nómina nunca se borran. Si la noche anterior no hubo respaldo, la limpieza no corre.

### Configurar y probar la impresora de etiquetas
1. En **Etiquetas** elige la **impresora** y el **tipo de papel**: **rollo continuo** (como el ticket) o **etiqueta de tamaño fijo** con su ancho y alto en milímetros (por ejemplo, 30 × 14).
2. Elige qué lleva la etiqueta: el nombre, el código escrito y el precio. A la derecha ves una **vista previa**: si algo se corta ahí, también se corta al imprimir.
3. En **Imprimir etiquetas** (a la derecha) escribe el **código**, el nombre y el precio si quieres, y la **cantidad**; pulsa **Imprimir etiquetas** y léela con el lector para comprobar que el código se entiende. Sirve también para imprimir cualquier código aparte de la prueba. Luego **Guardar configuración**.

@@IMG config-etiquetas.png | Configuración › Etiquetas.@@
@@L - **①** **Impresora de etiquetas.**
@@L - **②** **Tipo de papel:** rollo continuo o etiqueta de tamaño fijo.
@@L - **③** **Lo que lleva la etiqueta:** nombre, código y precio. El código sale grande y en negritas; en etiquetas bajas el nombre (y, con un código largo, el precio) se omite para dejarle lugar.
@@L - **④** **Vista previa** ampliada de la etiqueta.
@@L - **⑤** **Imprimir etiquetas:** escribe el código, el nombre, el precio y la cantidad.
@@L - **⑥** **Calibración de la impresión,** si la etiqueta sale corrida o cortada.

Las etiquetas bajas (20 mm de alto o menos, como las de 30 × 14) salen en versión compacta: el nombre en un renglón, las barras con todo el alto posible y, abajo, el código a la izquierda y el precio a la derecha. Si el código es largo, las barras salen más finas: prueba con el lector; si no lee, quita el nombre o el código escrito.

### Si la etiqueta sale corrida o cortada
1. En **Etiquetas › Calibración de la impresión**, pulsa **Imprimir regla de calibración**: sale una etiqueta con un borde y marcas cada milímetro.
2. Mira qué números alcanzaron a salir. Si todo sale corrido, usa **Correr y escalar**: milímetros a la derecha y hacia abajo, y el porcentaje de tamaño. Un número negativo corre a la izquierda o hacia arriba. (Por ejemplo, si todo sale pegado a la izquierda, prueba con **11** mm a la derecha.)
3. Si el papel del controlador no es el de tu etiqueta, elígelo en **Papel del controlador**.

> La calibración se guarda **en cada computadora**: hay que hacerla en cada tienda que imprima etiquetas.
"""

# ───────────────────────────── Avisos (solo JSystem) ─────────────────────────────
AVISOS_JS = """## Avisos e historial de cambios

### Avisos
El botón de la campana, arriba a la derecha de cada pantalla, abre **Avisos** y muestra lo que el sistema te informa: un traspaso que llegó, el avance de una garantía, un inventario listo para revisar, un ajuste de inventario hecho por un encargado… El número rojo son los que no has leído. Haz clic en uno para abrir la pantalla a la que se refiere; **Marcar todas como leídas** los limpia.

**Lo que ya viste cuenta como leído, en todos tus equipos:** al abrir Avisos, los que aparecen ahí se marcan como leídos en el servidor (siguen resaltados mientras no cambies de pantalla), así que no te vuelven a salir como pendientes en tu celular ni en otra computadora. Un aviso que llegue mientras tienes la pantalla abierta sigue pendiente hasta que lo veas.

**Pagos que no entran al cajón (administradores):** cada **venta con PayJoy**, cada **cobro por transferencia** (en una venta, aunque sea solo una parte de un pago Mixto), cada **abono por transferencia** a una cuenta por cobrar y cada **anticipo por transferencia** de una orden de servicio avisan a los administradores. El aviso dice el monto, la sucursal, quién lo registró y la referencia si se capturó, para que se pueda cotejar con la plataforma de PayJoy o con el banco. Al hacer clic abre Caja, Cuentas por cobrar o la orden.

**Llegan solos:** mientras tengas la sesión abierta, el sistema revisa cada 20 segundos. Cuando llega un aviso nuevo **suena una campanita**, sale un recuadro en la esquina de la pantalla (haz clic en él para abrir los avisos) y el número rojo se actualiza en todas las pantallas. Puedes **elegir el sonido** (Campana, Cristal, Suave, Din-don u OK) en esa misma pantalla: al escogerlo suena, y **Probar** lo repite. Si no quieres sonido, quita la casilla **Sonido al llegar un aviso** (cada computadora guarda su propia elección). En la versión web pasa lo mismo, con la página abierta; el celular solo suena si el navegador ya permitió el sonido (basta con haber tocado la pantalla una vez).

### Historial de cambios (administrador)
En Inventario, Descuentos y Empleados, el botón del reloj abre el **historial** de ese registro: quién lo cambió, cuándo y qué valor tenía antes y después.
"""

# ───────────────────────────── Sin conexión ─────────────────────────────
OFFLINE_JS = """## Trabajar sin conexión

Si se cae el internet o el servidor, JSystem **sigue trabajando** en esto:
- **Punto de Venta**.
- **Caja**: abrir el turno, mover efectivo y cerrar con su corte.
- **Recepción de equipos** para reparar.
- **Corte de Servicios**.
- **Abonos** a cuentas por cobrar.

Lo que captures se **guarda en la computadora** y se envía solo, **en orden**, cuando regresa la conexión. Arriba aparece un aviso de color, y en **Guardado en este equipo** ves cuántas cosas están pendientes.

- Las ventas conservan su **fecha y hora reales**.
- Las existencias se descuentan al enviarse. Si ya no había piezas, la venta se acepta igual porque ya ocurrió, y el stock puede quedar en negativo para revisarse.
- Si algo **no se acepta** (por ejemplo, un IMEI que ya se vendió), queda marcado con **error** en la lista de pendientes para que el encargado lo revise.
- El corte de caja sin conexión se calcula e imprime en el momento, y al volver la conexión se envía con sus fechas y horas reales.
- Una salida de efectivo no se deja si no alcanza el saldo guardado en la computadora.
- **Inventario** y **Equipos** se pueden **consultar** con la última copia guardada (el aviso rojo bajo el título dice de cuándo es). Dar de alta, editar, contar o ajustar sí necesitan conexión.

> Para trabajar así, la computadora debe haber abierto **Caja** o el **Punto de Venta** con conexión al menos una vez, y la persona debe haber iniciado sesión antes en esa computadora. El resto de las secciones (traspasos, compras, reportes…) necesitan conexión: si intentas entrar sin ella, el sistema avisa.
"""
OFFLINE_WEB = """## Trabajar sin conexión

La **versión web** necesita internet. Si se cae, usa **JSystem** en la computadora de la tienda: ahí siguen funcionando el Punto de Venta, la Caja, la recepción de equipos, el Corte de Servicios y los abonos. Lo que captures se guarda en esa computadora y se envía solo, en orden, cuando regresa la conexión.

- Las ventas hechas sin conexión conservan su **fecha y hora reales**.
- Si algo **no se acepta** al enviarse (por ejemplo, un IMEI que ya se vendió), queda marcado con **error** en **Guardado en este equipo** para que el encargado lo revise.
- Para entrar sin conexión, la persona debe haber iniciado sesión antes en esa computadora.
"""

# ───────────────────────────── Atajos ─────────────────────────────
ATAJOS_JS = """## Atajos de teclado

| Dónde | Tecla | Qué hace |
|---|---|---|
| Todo el programa | F1 | Abre esta ayuda en el tema de la pantalla actual |
| Todo el programa | Ctrl + 1 … 9 | Abre las primeras secciones del menú |
| Punto de Venta | F2 | Lleva el cursor al buscador (o lector de códigos) |
| Punto de Venta | Enter | Agrega el producto cuyo código escribiste o que quedó solo en la lista |
| Punto de Venta | ← → | Cambia de categoría: Todos, Equipos, Accesorios, Servicios |
| Punto de Venta | F4 | Lleva el cursor a los datos del cliente |
| Punto de Venta | F9 | Procesa la venta |
| Punto de Venta | + / − | Suma o resta una pieza a la línea marcada |
| Punto de Venta | Supr | Quita la línea marcada |
| Punto de Venta | Esc | Limpia el buscador |
| Corte de Servicios | ↑ ↓ ← → o Enter | Pasa de un campo a otro, como en Excel |
| Listas desplegables con varias opciones | Escribir | Abre un buscador: escribe parte del nombre (sin importar mayúsculas ni acentos) y pulsa Enter para elegir |

Con texto escrito en un campo, **+**, **−** y **Supr** son texto normal.

> En las listas desplegables con varias opciones (colores, categorías, proveedores…) también puedes **hacer clic y escribir** para buscar, en lugar de recorrer toda la lista.
"""
ATAJOS_WEB = """## Atajos de teclado

En la web casi todo se hace tocando. Los atajos de teclado están en **JSystem**: **F1** (ayuda), **F2** (buscar), **F4** (cliente), **F9** (cobrar), **← →** (cambiar de categoría) y **Ctrl + 1 … 9** (secciones del menú).

En las listas desplegables con varias opciones (colores, categorías, proveedores…) puedes **tocar y escribir** para buscar, en lugar de recorrer toda la lista.
"""

# ───────────────────────────── Rutina y preguntas ─────────────────────────────
RUTINA = """## Rutina diaria sugerida

### Al abrir
1. Inicia sesión con tu usuario.
2. En **Caja**, abre la caja con el fondo contado.
3. Revisa que no haya avisos de color arriba (conexión o ventas pendientes).
4. Encargados: revisa en **Inventario** los productos con poca existencia.

### Durante el día
- Cobra en el **Punto de Venta**.
- Registra los gastos y retiros como **movimientos de caja**, siempre con su motivo.
- Recibe equipos para reparar en **Órdenes de Servicio** y cobra los abonos en **Cuentas por Cobrar**.
- Cuando llegue mercancía, ingrésala en **Inventario** o **Equipos** (o recíbela con un **traspaso**) y registra lo que debes al proveedor en **Compras**.

### Al cerrar
1. Cuenta el efectivo y haz el **corte** en **Caja**.
2. Encargado: captura el **Corte de Servicios** del día.
3. Revisa que no queden pendientes por enviar.
4. Cierra tu sesión.

### De vez en cuando
- **Inventario físico**: una vez al mes, por temporada y cuando cambia el encargado de la tienda.
- **Control de mermas** y **Reportes**: para ver cómo va el negocio y qué está parado.
"""

FAQ_COMUN = """## Preguntas frecuentes

### Me dice «La caja está cerrada» al cobrar
Abre la caja en **Caja** con el fondo inicial y vuelve a cobrar.

### No encuentro un producto en el punto de venta
El catálogo solo se muestra al buscar. Escribe parte del nombre o el código, o elige una categoría. Si no aparece, revisa en **Inventario** si tiene existencia en tu tienda.

### El corte me salió con faltante o sobrante
El corte compara lo que contaste con lo que el sistema esperaba. Revisa que no falte registrar un gasto, un retiro o un abono en efectivo, vuelve a contar y escribe una observación. El corte ya guardado no se cambia: queda como evidencia.

### Me equivoqué en una venta
Si fue hace poco y no tiene devoluciones ni abonos, un encargado o administrador puede **cancelarla** en **Historial de ventas**. Si el cliente ya se llevó el producto y quiere regresarlo, usa **Devoluciones**.

### Capturé mal un IMEI
Avisa a un administrador: un IMEI registrado no se edita desde el punto de venta. Con un inventario físico o un ajuste se corrige.

### Olvidé mi contraseña
Un administrador la cambia en **Empleados**. Si te la sabes y quieres cambiarla, usa **Cambiar mi contraseña** (en JSystem, la llave de arriba a la derecha; en la web, **Ajustes**).

### Me aparece otra sucursal de la que debería
Si te cambiaron de sucursal hace poco, **cierra sesión y vuelve a entrar**. Un encargado siempre trabaja con la tienda de su usuario; un vendedor o un administrador, con la sucursal que tenga configurada la computadora (JSystem) o la que elija arriba (web).
{extra}
## Acerca de y soporte

Cuando pidas ayuda, explica **qué estabas haciendo** y **qué mensaje apareció**; una captura de pantalla ayuda mucho. Anota también tu usuario y la tienda desde donde trabajas.
"""
FAQ_JS = FAQ_COMUN.format(extra="""
### Una venta o un abono quedó «con error» en pendientes
El servidor lo rechazó al enviarlo (por ejemplo, un IMEI ya vendido). Abre **Guardado en este equipo**, lee el motivo y avisa al encargado.

### El ticket sale cortado o no imprime
En **Configuración › Ticket e impresora** elige la impresora de esta computadora y revisa el texto del ticket. Por seguridad del personal, los tickets (venta, corte, inventario) llevan **solo el nombre de pila** de quien atendió o contó, sin apellidos. Prueba con una venta de muestra. Si usas papel de **58 mm**, elige ese ancho: los tickets largos salen en varias hojas en lugar de cortarse.

### ¿Cómo sé si estoy en línea?
Si todo está bien, no aparece ningún indicador. Si se pierde la conexión o hay ventas pendientes, arriba aparece un aviso de color (rojo sin conexión, amarillo mientras se envían). Se envían solas al reconectar.
""")
FAQ_WEB = FAQ_COMUN.format(extra="""
### ¿Cómo sé si estoy en línea?
La barra de conexión de arriba lo indica. Si dice que hay pendientes, se envían solos al reconectar.
""")


def armar(*partes, web=False):
    """Une las secciones. Las imágenes (@@IMG archivo | pie@@) y sus leyendas (@@L ...) solo van en el manual de JSystem."""
    texto = "\n".join(p.strip("\n") + "\n" for p in partes).replace("\r\n", "\n")
    salida = []
    for linea in texto.split("\n"):
        if linea.startswith("@@L "):
            if not web:
                salida.append(linea[4:])
            continue
        if linea.startswith("@@WL "):
            if web:
                salida.append(linea[5:])
            continue
        m = re.match(r"^@@(IMG|WEB) (.+?) \| (.*)@@$", linea)
        if m:
            if (m.group(1) == "WEB") == web:
                salida.append("![%s](img/%s)" % (m.group(3).strip(), m.group(2).strip()))
            continue
        salida.append(linea)
    return "\n".join(salida)


JS = armar(INTRO, PRIMEROS_JS, ROLES, POS_JS, CAJA_JS, DEVOLUCIONES, INVENTARIO_JS, EQUIPOS_JS, RASTREO, INVFIS_JS, MERMAS, TRASPASOS_JS,
           CLIENTES, GARANTIAS_JS, ORDENES_JS, SERV_JS, COMPRAS_JS, DESCUENTOS_JS, REPORTES_JS, FINANZAS_TALLER_JS, TAREAS, EMPLEADOS_JS, CONFIG_JS, AVISOS_JS,
           OFFLINE_JS, ATAJOS_JS, RUTINA, FAQ_JS)
WEB = armar(web=True, *(INTRO, PRIMEROS_WEB, ROLES, POS_WEB, CAJA_WEB, DEVOLUCIONES, INVENTARIO_WEB, EQUIPOS_WEB, RASTREO, INVFIS_WEB, MERMAS, TRASPASOS_WEB,
            CLIENTES, GARANTIAS_WEB, ORDENES_WEB, SERV_WEB, COMPRAS_WEB, DESCUENTOS_WEB, REPORTES_WEB, TAREAS, EMPLEADOS_WEB,
            OFFLINE_WEB, ATAJOS_WEB, RUTINA, FAQ_WEB))

for ruta, texto in ((RUTA_JS, JS), (RUTA_WEB, WEB)):
    with io.open(ruta, "w", encoding="utf-8", newline="\n") as f:
        f.write(texto)
    print(ruta, len(texto), "caracteres,", texto.count("\n"), "líneas")
