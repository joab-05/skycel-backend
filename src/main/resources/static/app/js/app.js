/**
 * Skycel · Web para celular y tablet. Una sola página con ruteo por hash (#/...). Usa las mismas rutas de la
 * API que JSystem, con JWT en localStorage.
 *
 * Sistema de punto de venta: vender (equipos por IMEI, PayJoy, promoción y descuentos con aprobación), inventario y equipos, traspasos,
 * caja, clientes, cuentas por cobrar, reportes y devoluciones, más el taller de reparaciones (recepción con cola sin conexión, órdenes
 * y garantías), el corte de servicios, los permisos por rol y empleados. Lo que necesita pago mixto o cambio de producto por otro
 * sigue en JSystem. Las pantallas nuevas viven en js/*.js (pos, equipos, promocion, permisos, inventariofisico, garantias, servicios).
 */

const PERSONAL = ['ROOT', 'ADMIN', 'ENCARGADO_TIENDA', 'VENDEDOR']; // puede recibir equipos, ver/crear clientes, garantías
const TALLER_ROLES = ['ROOT', 'ADMIN', 'TECNICO'];                  // puede trabajar el taller
const SUPERIOR = ['ROOT', 'ADMIN'];                                  // ve todas las tiendas y asigna técnico
const GESTOR_ROLES = ['ROOT', 'ADMIN', 'ENCARGADO_TIENDA'];          // cuentas por cobrar y reportes de ventas

const root = document.getElementById('root');
const encabezado = document.getElementById('encabezado');
const navInferior = document.getElementById('nav-inferior');
const sidebar = document.getElementById('sidebar');
const usuarioActualEl = document.getElementById('usuario-actual');
const barraConexion = document.getElementById('barra-conexion');

// ── Utilidades ──────────────────────────────────────────────────────────────

function escapar(s) {
  if (s === null || s === undefined) return '';
  return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}
function navegar(hash) { location.hash = hash; }
function formatoFecha(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  if (isNaN(d.getTime())) return iso;
  return d.toLocaleDateString('es-MX', { day: '2-digit', month: 'short' }) + ' ' +
    d.toLocaleTimeString('es-MX', { hour: '2-digit', minute: '2-digit', hour12: true });
}
/** Sin centavos cuando son cero ($15,999); con ellos si el monto los trae (una comisión, un porcentaje): $1,234.50. Igual que JSystem. */
function formatoDinero(n) {
  const v = Number(n || 0);
  const entero = Math.abs(v - Math.round(v)) < 0.005;
  return '$' + (entero ? Math.round(v) : v).toLocaleString('es-MX', entero ? { maximumFractionDigits: 0 } : { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}
/** Fecha/hora local del dispositivo en el formato que espera el backend (sin 'Z': es hora local, no UTC). */
function fechaLocalISO(d) {
  const pad = n => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}
function uuid() {
  if (crypto.randomUUID) return crypto.randomUUID();
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => {
    const r = Math.random() * 16 | 0, v = c === 'x' ? r : (r & 0x3 | 0x8);
    return v.toString(16);
  });
}
function pastillaEstado(estadoDisplay) {
  const claves = { 'Recibida': 'recibida', 'En reparación': 'reparacion', 'Lista para entrega': 'lista', 'Entregada': 'entregada', 'Cancelada': 'cancelada', 'Sin reparación': 'cancelada' };
  const c = claves[estadoDisplay] || 'recibida';
  return `<span class="pastilla ${c}">${escapar(estadoDisplay)}</span>`;
}

let mensajeTimeout = null;
function mostrarMensaje(contenedor, texto, tipo) {
  const div = contenedor.querySelector('.mensaje-flotante') || (() => {
    const d = document.createElement('div');
    d.className = 'mensaje-flotante';
    contenedor.prepend(d);
    return d;
  })();
  div.innerHTML = `<div class="mensaje ${tipo}">${escapar(texto)}</div>`;
  clearTimeout(mensajeTimeout);
  if (tipo !== 'error') mensajeTimeout = setTimeout(() => { div.innerHTML = ''; }, 4000);
}

/**
 * Ventana encima de la pantalla (la web no tiene otra forma de preguntar varias cosas a la vez). Devuelve el elemento del
 * cuerpo y la función para cerrarla; se cierra con la ✕, con Escape o al cambiar de pantalla, nunca por tocar afuera.
 */
function abrirVentana(titulo, html, alCerrar) {
  const fondo = document.createElement('div');
  fondo.className = 'ventana-fondo';
  fondo.innerHTML = `<div class="ventana" role="dialog" aria-modal="true">
    <div class="ventana-cab"><h2>${escapar(titulo)}</h2><button type="button" class="ventana-x" title="Cerrar">${ic('x')}</button></div>
    <div class="ventana-cuerpo">${html}</div></div>`;
  document.body.appendChild(fondo);
  const tecla = (e) => { if (e.key === 'Escape') cerrar(); };
  const cerrar = () => {
    if (!fondo.isConnected) return;
    fondo.remove();
    document.removeEventListener('keydown', tecla);
    window.removeEventListener('hashchange', cerrar);
    if (alCerrar) alCerrar();
  };
  fondo.querySelector('.ventana-x').onclick = cerrar;
  document.addEventListener('keydown', tecla);
  window.addEventListener('hashchange', cerrar);
  return { cuerpo: fondo.querySelector('.ventana-cuerpo'), cerrar, abierta: () => fondo.isConnected };
}

// ── Encabezado / barra de conexión ───────────────────────────────────────────

function actualizarBarraConexion() {
  const s = Sesion.obtener();
  if (!s) { barraConexion.className = 'oculto'; return; }
  Net.cantidadPendiente().then(pend => {
    Net.cantidadConError().then(err => {
      if (Net.enLinea()) {
        barraConexion.className = pend > 0 ? 'enviando' : 'en-linea';
        barraConexion.textContent = pend > 0 ? `Enviando ${pend} recepción(es) guardada(s)...` : '';
      } else {
        barraConexion.className = '';
        barraConexion.textContent = `Sin conexión — se guarda en este dispositivo${pend > 0 ? ' · ' + pend + ' por enviar' : ''}`;
      }
      if (err > 0) barraConexion.textContent += `  ·  ${ic('triangle-alert')} ${err} para revisar`;
      barraConexion.style.display = (Net.enLinea() && pend === 0 && err === 0) ? 'none' : 'block';
      barraConexion.onclick = () => navegar('#/pendientes');
      barraConexion.style.cursor = 'pointer';
    });
  });
}
Net.agregarOyente(actualizarBarraConexion);

async function actualizarEncabezado() {
  const s = Sesion.obtener();
  if (!s) { encabezado.classList.add('oculto'); navInferior.classList.add('oculto'); sidebar.classList.add('oculto'); return; }
  encabezado.classList.remove('oculto');
  navInferior.classList.remove('oculto');
  sidebar.classList.remove('oculto');
  usuarioActualEl.textContent = `${s.nombreCompleto || s.username} · ${etiquetaRol(s.rol)}`;
  await dibujarSelectorTiendaTrabajo(s);
  dibujarNavInferior();
  await dibujarSidebar();
}

/** Al entrar, un apoyo (vendedor) dice en qué sucursal va a trabajar: de ahí salen las cajas, las ventas y el inventario. */
async function pantallaElegirSucursal() {
  const s = Sesion.obtener();
  if (!s || !s.sucursalPendiente) { navegar('#/menu'); return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('house') + ' ¿En qué sucursal vas a trabajar?', 'Las cajas, las ventas y el inventario se manejan con la sucursal que elijas aquí; no con la de tu alta')}
    <div class="tarjeta"><div id="su-lista"><div class="vacio">Cargando...</div></div></div>`;
  const lista = document.getElementById('su-lista');
  try {
    const tiendas = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen && t.activo !== false);
    lista.innerHTML = tiendas.map(t => `<button type="button" class="btn btn-azul su-tienda" data-id="${t.codti}" style="display:block;width:100%;margin:8px 0;padding:14px;">${escapar(t.nombre)}</button>`).join('')
      || '<div class="vacio">No hay sucursales disponibles.</div>';
    lista.querySelectorAll('.su-tienda').forEach(b => b.onclick = () => {
      const t = tiendas.find(x => String(x.codti) === b.dataset.id);
      Sesion.cambiarTienda(t.codti, t.nombre);
      navegar('#/menu');
    });
  } catch (err) {
    lista.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="location.reload()">Reintentar</button>`;
  }
}

/**
 * Un vendedor no tiene sucursal fija: rota día a día según dónde se le necesite (o cubre a un encargado que
 * descansa). Este selector, visible solo para su rol, cambia la sucursal con la que trabaja en el momento —
 * el back ya no exige que coincida con la tienda de su alta (esa sigue siendo su tienda de nómina/RH).
 */
async function dibujarSelectorTiendaTrabajo(s) {
  const cont = document.getElementById('tienda-trabajo');
  if (!cont) return;
  if (s.rol !== 'VENDEDOR') { cont.classList.add('oculto'); cont.innerHTML = ''; return; }
  cont.classList.remove('oculto');
  cont.innerHTML = `<select id="sel-tienda-trabajo"><option>${escapar(s.nombreTienda || 'Cargando...')}</option></select>`;
  try {
    const tiendas = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen);
    const sel = document.getElementById('sel-tienda-trabajo');
    if (!sel) return; // la pantalla pudo cambiar mientras se cargaba
    sel.innerHTML = tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
    if (s.codti != null) sel.value = s.codti;
    sel.onchange = () => {
      const t = tiendas.find(x => x.codti === Number(sel.value));
      if (!t) return;
      Sesion.cambiarTienda(t.codti, t.nombre);
      render(); // el hash no cambia, así que hay que forzar el re-dibujado de la pantalla actual
    };
  } catch { /* si falla, se queda mostrando la tienda actual sin poder cambiarla */ }
}
function etiquetaRol(rol) {
  return ({ ROOT: 'Administrador', ADMIN: 'Administrador', ENCARGADO_TIENDA: 'Encargado', VENDEDOR: 'Vendedor', TECNICO: 'Técnico' })[rol] || rol;
}

function dibujarNavInferior() {
  const s = Sesion.obtener();
  if (!s) return;
  const ruta = location.hash.split('/')[1] || 'menu';
  const items = [{ h: '#/menu', i: ic('house'), t: 'Inicio', clave: 'menu' }];
  if (Sesion.tiene('VENTA_CREAR')) {
    items.push({ h: '#/pos', i: ic('shopping-cart'), t: 'Vender', clave: 'pos' });
    items.push({ h: '#/inventario', i: ic('package'), t: 'Inventario', clave: 'inventario' });
    items.push(Sesion.tiene('CAJA_MOVIMIENTOS')
      ? { h: '#/caja', i: ic('receipt'), t: 'Caja', clave: 'caja' }
      : { h: '#/clientes', i: ic('users'), t: 'Clientes', clave: 'clientes' });
  } else {
    items.push({ h: '#/taller', i: ic('wrench'), t: 'Taller', clave: 'taller' });
    items.push({ h: '#/inventario', i: ic('package'), t: 'Inventario', clave: 'inventario' });
    items.push({ h: '#/consultar', i: ic('search'), t: 'Buscar', clave: 'consultar' });
  }
  navInferior.innerHTML = items.map(it =>
    `<button data-h="${it.h}" class="${ruta === it.clave ? 'activo' : ''}"><span class="icono">${it.i}</span>${it.t}</button>`
  ).join('');
  navInferior.querySelectorAll('button').forEach(b => b.onclick = () => navegar(b.dataset.h));
}

/** Cuenta de productos bajo stock para el badge de Inventario — se cachea 60s para no pedirla en cada navegación. */
let bajoStockCache = { codti: null, valor: null, expira: 0 };
async function obtenerBajoStock(codti) {
  if (codti == null) return null;
  if (bajoStockCache.codti === codti && Date.now() < bajoStockCache.expira) return bajoStockCache.valor;
  try {
    const productos = await api('GET', `/api/productos/tienda/${codti}/bajo-stock`);
    bajoStockCache = { codti, valor: productos.length, expira: Date.now() + 60000 };
  } catch { /* se deja el valor cacheado anterior (o null) si falla */ }
  return bajoStockCache.codti === codti ? bajoStockCache.valor : null;
}

/**
 * Lista completa de módulos según el rol, agrupada por área de trabajo — la usan tanto la pantalla de
 * Inicio (celular) como la barra lateral (escritorio). `grupo: null` deja el ítem sin encabezado de grupo.
 */
function itemsMenu(s, pend, err, bajoStock) {
  const items = [];
  // Cada sección aparece si el rol de quien entró tiene el permiso de usarla (root los cambia en «Permisos»), igual que en JSystem
  const tiene = Sesion.tiene;
  const vendeOInventaria = tiene('VENTA_CREAR', 'INVENTARIO_AJUSTAR', 'INVENTARIO_EDITAR', 'INVENTARIO_FISICO', 'TRASPASOS');
  if (tiene('VENTA_CREAR')) items.push({ h: '#/pos', i: ic('shopping-cart'), t: 'Punto de venta', grupo: 'Ventas' });
  if (tiene('DEVOLUCION_SOLICITAR')) items.push({ h: '#/devoluciones', i: ic('undo-2'), t: 'Devoluciones', grupo: 'Ventas' });
  if (tiene('CORTE_SERVICIOS_CAPTURAR')) items.push({ h: '#/servicios', i: ic('receipt'), t: 'Corte de servicios', grupo: 'Ventas' });
  if (vendeOInventaria || s.rol === 'TECNICO') items.push({ h: '#/inventario', i: ic('package'), t: 'Inventario', badge: bajoStock > 0 ? bajoStock : null, grupo: 'Inventario' });
  if (vendeOInventaria) items.push({ h: '#/equipos', i: ic('smartphone'), t: 'Equipos', grupo: 'Inventario' });
  if (tiene('INVENTARIO_FISICO', 'INVENTARIO_CONFIRMAR')) items.push({ h: '#/inventario-fisico', i: ic('scan-barcode'), t: 'Inventario físico', grupo: 'Inventario' });
  if (vendeOInventaria) items.push({ h: '#/rastreo', i: ic('route'), t: 'Rastreo de equipos', grupo: 'Inventario' });
  if (tiene('INVENTARIO_AJUSTAR')) items.push({ h: '#/mermas', i: ic('triangle-alert'), t: 'Control de mermas', grupo: 'Inventario' });
  if (tiene('TRASPASOS') && (s.rol !== 'TECNICO' || s.tecnicoEncargado)) items.push({ h: '#/traspasos', i: ic('truck'), t: 'Traspasos', grupo: 'Inventario' });
  if (puedeAjustarExistencias()) items.push({ h: '#/ajuste-existencias', i: ic('clipboard-list'), t: 'Ajuste de existencias', grupo: 'Inventario' });
  if (puedeEditarArticulos()) items.push({ h: '#/editar-articulos', i: ic('clipboard-pen'), t: 'Editar artículos', grupo: 'Inventario' });
  if (tiene('CATALOGOS_EDITAR')) items.push({ h: '#/catalogos', i: ic('list'), t: 'Catálogos', grupo: 'Inventario' });
  if (tiene('INVENTARIO_EDITAR')) items.push({ h: '#/precios', i: ic('badge-dollar-sign'), t: 'Precios', grupo: 'Finanzas' });
  if (tiene('DESCUENTOS')) items.push({ h: '#/descuentos', i: ic('tags'), t: 'Descuentos', grupo: 'Finanzas' });
  if (tiene('CAJA_MOVIMIENTOS')) items.push({ h: '#/caja', i: ic('receipt'), t: 'Caja', grupo: 'Finanzas' });
  if (tiene('COMPRAS')) items.push({ h: '#/compras', i: ic('shopping-bag'), t: 'Compras y cuentas por pagar', grupo: 'Finanzas' });
  if (tiene('CUENTAS_COBRAR')) items.push({ h: '#/cxc', i: ic('credit-card'), t: 'Cuentas por cobrar', grupo: 'Finanzas' });
  if (tiene('VENTA_HISTORIAL', 'REPORTES_GERENCIA')) items.push({ h: '#/reportes', i: ic('chart-column'), t: 'Reportes', grupo: 'Finanzas' });
  if (tiene('VENTA_CREAR', 'CLIENTE_EDITAR')) items.push({ h: '#/clientes', i: ic('users'), t: 'Clientes', grupo: 'Clientes' });
  if (tiene('GARANTIAS')) items.push({ h: '#/garantias', i: ic('shield-check'), t: 'Garantías', grupo: 'Clientes' });
  if (tiene('ORDEN_RECIBIR')) items.push({ h: '#/recepcion', i: ic('inbox'), t: 'Recibir equipo', grupo: 'Taller' });
  if (tiene('TALLER_TRABAJAR')) items.push({ h: '#/taller', i: ic('wrench'), t: 'Taller', grupo: 'Taller' });
  if (tiene('ORDEN_CONSULTAR', 'ORDEN_RECIBIR', 'TALLER_TRABAJAR')) items.push({ h: '#/consultar', i: ic('search'), t: 'Consultar orden', grupo: 'Taller' });
  if (tiene('ORDEN_CONSULTAR', 'ORDEN_RECIBIR')) items.push({ h: '#/por-recoger', i: ic('package-check'), t: 'Equipos por recoger', grupo: 'Taller' });
  if (tiene('ORDEN_CONSULTAR', 'TALLER_TRABAJAR') && (SUPERIOR.includes(s.rol) || s.rol === 'ENCARGADO_TIENDA' || s.tecnicoEncargado)) items.push({ h: '#/reporte-taller', i: ic('chart-column'), t: 'Reporte del taller', grupo: 'Taller' });
  if (tiene('TAREAS_VER')) items.push({ h: '#/tareas', i: ic('clipboard-check'), t: 'Tareas', grupo: 'Tareas' });
  if (tiene('EMPLEADOS_ADMIN')) items.push({ h: '#/empleados', i: ic('briefcase'), t: 'Empleados', grupo: 'Administración' });
  if (Sesion.tiene('PERMISOS_ADMIN')) items.push({ h: '#/permisos', i: ic('lock'), t: 'Permisos', grupo: 'Administración' });
  if (tiene('NOMINA')) items.push({ h: '#/nomina', i: ic('banknote'), t: 'Nómina', grupo: 'Administración' });
  if (tiene('NOMINA')) items.push({ h: '#/comisiones', i: ic('percent'), t: 'Comisiones', grupo: 'Administración' });
  if (tiene('DESCANSOS')) items.push({ h: '#/descansos', i: ic('calendar'), t: 'Descansos', grupo: 'Administración' });
  items.push({ h: '#/ayuda', i: ic('circle-help'), t: 'Ayuda', grupo: null });
  items.push({ h: '#/pendientes', i: ic('cloud-upload'), t: 'Guardado en el equipo', badge: (pend + err) > 0 ? (pend + err) : null, grupo: null });
  return items;
}

/** Barra lateral de escritorio: los mismos módulos que la pantalla de Inicio, agrupados, siempre visibles (CSS la oculta en celular/tablet). */
async function dibujarSidebar() {
  const s = Sesion.obtener();
  if (!s) return;
  const pend = await Net.cantidadPendiente();
  const err = await Net.cantidadConError();
  const bajoStock = await obtenerBajoStock(s.codti);
  const items = itemsMenu(s, pend, err, bajoStock);
  const ruta = location.hash.split('/')[1] || 'menu';
  let grupoAnterior;
  const filas = items.map(it => {
    const encabezadoGrupo = it.grupo !== grupoAnterior
      ? (grupoAnterior = it.grupo, it.grupo ? `<div class="sidebar-grupo">${escapar(it.grupo)}</div>` : '<div class="sidebar-separador"></div>')
      : '';
    return encabezadoGrupo + `
      <button data-h="${it.h}" class="g-${claseGrupo(it.grupo)} ${ruta === it.h.slice(2) ? 'activo' : ''}">
        <span class="icono">${it.i}</span><span class="texto">${escapar(it.t)}</span>
        ${it.badge ? `<span class="badge">${it.badge}</span>` : ''}
      </button>`;
  }).join('');
  const nombreUsuario = s.nombreCompleto || s.username;
  sidebar.innerHTML = `
    <div class="sidebar-marca" id="sidebar-inicio"><span class="logo ${LOGO.tiene ? 'con-imagen' : ''}">${logoHtml()}</span> Skycel</div>
    <div class="sidebar-items">
      <button data-h="#/menu" class="g-otro ${ruta === 'menu' ? 'activo' : ''}"><span class="icono">${ic('house')}</span><span class="texto">Inicio</span></button>
      ${filas}
    </div>
    <div class="sidebar-usuario">
      <div class="su-avatar">${escapar(nombreUsuario.trim().charAt(0).toUpperCase())}</div>
      <div class="su-datos"><div class="su-nombre">${escapar(nombreUsuario)}</div><div class="su-rol">${escapar(etiquetaRol(s.rol))}</div></div>
      <button class="su-salir" id="su-salir" title="Cerrar sesión" aria-label="Cerrar sesión">${ic('log-out')}</button>
    </div>`;
  sidebar.querySelectorAll('button[data-h]').forEach(b => b.onclick = () => navegar(b.dataset.h));
  document.getElementById('sidebar-inicio').onclick = () => navegar('#/menu');
  document.getElementById('su-salir').onclick = () => document.getElementById('btn-salir').click();
}

document.getElementById('btn-salir').onclick = () => {
  if (!confirm('¿Cerrar sesión?')) return;
  Sesion.limpiar();
  navegar('#/login');
};
document.getElementById('btn-ajustes').onclick = () => navegar('#/ajustes');
document.getElementById('btn-notificaciones').onclick = () => navegar('#/notificaciones');

// ── Router ────────────────────────────────────────────────────────────────

/**
 * Formato de los campos de captura: los montos llevan «$» y solo dos decimales (y se completan a «0.00» al salir del campo), y los
 * teléfonos solo aceptan 10 dígitos. Se aplica solo a cada campo nuevo que aparece en pantalla.
 */
const SELECTOR_MONEDA = '[data-moneda], #tc-sig, #tc-fondo, #tc-contado, #rc-anticipo-monto, #ea-precio, #ea-costo, #pc-monto, #np-precio-venta, #np-precio-compra, '
  + '#ef-sueldo, #df-minimo, #cn-monto, #cj-monto, #ab-monto, #nmd-p-monto, #nmd-d-monto, #ep-monto, #cc-umbral';
function mejorarCampos(raiz) {
  if (!raiz || !raiz.querySelectorAll) return;
  raiz.querySelectorAll(SELECTOR_MONEDA).forEach(el => {
    if (el.tagName !== 'INPUT' || el.dataset.formato) return;
    el.dataset.formato = '1';
    el.classList.add('moneda');
    el.addEventListener('keydown', (e) => { if (['e', 'E', '+', '-'].includes(e.key)) e.preventDefault(); });
    el.addEventListener('input', () => {
      const recortado = el.value.replace(/(\.\d{2})\d+$/, '$1');
      if (recortado !== el.value) el.value = recortado;
    });
    el.addEventListener('blur', () => { if (el.value !== '' && !isNaN(Number(el.value))) el.value = Number(el.value).toFixed(2); });
  });
  raiz.querySelectorAll('input[inputmode="tel"]').forEach(el => {
    if (el.dataset.formato) return;
    el.dataset.formato = '1';
    el.maxLength = 10;
    el.addEventListener('input', () => {
      const digitos = el.value.replace(/\D/g, '').slice(0, 10);
      if (digitos !== el.value) el.value = digitos;
    });
    if (el.value) el.value = el.value.replace(/\D/g, '').slice(-10);
  });
}
new MutationObserver((cambios) => {
  for (const c of cambios) c.addedNodes.forEach(n => { if (n.nodeType === 1) mejorarCampos(n); });
}).observe(document.body, { childList: true, subtree: true });

async function render() {
  const s = Sesion.obtener();
  const hash = location.hash || (s ? '#/menu' : '#/login');
  const [, ruta, param] = hash.split('/');

  if (!s && ruta !== 'login') { navegar('#/login'); return; }
  if (s && ruta === 'login') { navegar('#/menu'); return; }
  if (s && s.sucursalPendiente && ruta !== 'sucursal') { navegar('#/sucursal'); return; }

  // Una vez por carga de la página se traen los permisos del rol (root los puede haber cambiado): si cambiaron, se redibuja
  if (s && !s.permisos) await Sesion.cargarPermisos(true);
  else if (s) Sesion.cargarPermisos().then(cambio => { if (cambio) render(); });
  if (s && !window.__revisorDeSesion) {
    // Cada par de minutos (y al volver a la pestaña) se revisa si le cambiaron la sucursal, el rol o los permisos
    window.__revisorDeSesion = true;
    const revisar = () => Sesion.cargarPermisos(true).then(cambio => { if (cambio && Sesion.activa()) render(); });
    setInterval(revisar, 120000);
    document.addEventListener('visibilitychange', () => { if (!document.hidden && Sesion.activa()) revisar(); });
  }
  await actualizarEncabezado();
  actualizarBarraConexion();

  try {
    if (ruta === 'login') return pantallaLogin();
    if (ruta === 'sucursal') return pantallaElegirSucursal();
    if (ruta === 'menu') return pantallaMenu();
    if (ruta === 'recepcion') return pantallaRecepcion();
    if (ruta === 'taller') return pantallaTaller();
    if (ruta === 'consultar') return pantallaConsultar();
    if (ruta === 'por-recoger') return pantallaPorRecoger();
    if (ruta === 'reporte-taller') return pantallaReporteTaller();
    if (ruta === 'pendientes') return pantallaPendientes();
    if (ruta === 'orden' && param) return pantallaOrdenDetalle(param);
    if (ruta === 'clientes') return pantallaClientes();
    if (ruta === 'cliente' && param) return pantallaClienteDetalle(param);
    if (ruta === 'cxc') return pantallaCxC();
    if (ruta === 'cuenta' && param) return pantallaCuentaDetalle(param);
    if (ruta === 'compras') return pantallaCompras();
    if (ruta === 'compra-nueva') return pantallaCompraNueva();
    if (ruta === 'compra' && param) return pantallaCompraDetalle(param);
    if (ruta === 'auditoria' && param) return pantallaAuditoria(param);
    if (ruta === 'descuentos') return pantallaDescuentos();
    if (ruta === 'precios') return pantallaPrecios();
    if (ruta === 'ajuste-existencias') return pantallaAjusteExistencias();
    if (ruta === 'garantias') return pantallaGarantias();
    if (ruta === 'garantia' && param) return pantallaGarantiaDetalle(param);
    if (ruta === 'reportes') return pantallaReportes();
    if (ruta === 'gastos-fijos') return pantallaGastosFijos();
    if (ruta === 'inventario') return pantallaInventario();
    if (ruta === 'producto' && param) return pantallaProductoDetalle(param);
    if (ruta === 'editar-articulos') return pantallaEditarArticulos(param);
    if (ruta === 'caja') return pantallaCaja();
    if (ruta === 'corte' && param) return pantallaCorte(param);
    if (ruta === 'empleados') return pantallaEmpleados();
    if (ruta === 'empleado' && param) return pantallaEmpleadoDetalle(param);
    if (ruta === 'pos') return pantallaPOS();
    if (ruta === 'traspasos') return pantallaTraspasos();
    if (ruta === 'inventario-fisico') return pantallaInventarioFisico(param);
    if (ruta === 'mermas') return pantallaMermas();
    if (ruta === 'rastreo') return pantallaRastro(param);
    if (ruta === 'tareas') return pantallaTareas();
    if (ruta === 'nomina') return pantallaNomina();
    if (ruta === 'nomina-detalle' && param) return pantallaNominaDetalle(param);
    if (ruta === 'nomina-historial') return pantallaNominaHistorial();
    if (ruta === 'descansos') return pantallaDescansos();
    if (ruta === 'comisiones') return pantallaComisiones();
    if (ruta === 'traspaso' && param) return pantallaTraspasoDetalle(param);
    if (ruta === 'traspaso-nuevo') return pantallaTraspasoNuevo(param);
    if (ruta === 'faltantes') return pantallaFaltantes();
    if (ruta === 'devoluciones') return pantallaDevoluciones();
    if (ruta === 'devolucion' && param) return pantallaDevolucionDetalle(param);
    if (ruta === 'ajustes') return pantallaAjustes();
    if (ruta === 'ayuda') return pantallaAyuda(param);
    if (ruta === 'notificaciones') return pantallaNotificaciones();
    if (ruta === 'catalogos') return pantallaCatalogos();
    if (ruta === 'equipos') return pantallaEquipos();
    if (ruta === 'servicios') return pantallaServicios();
    if (ruta === 'permisos') return pantallaPermisos();
    navegar('#/menu');
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.message || 'Ocurrió un error')}</div>
      <button class="btn btn-gris" onclick="navegar('#/menu')">Ir al inicio</button></div>`;
  }
}
window.addEventListener('hashchange', render);
window.navegar = navegar;

// ── Logo del negocio ──────────────────────────────────────────────────────
// El administrador sube un logo en Ajustes; se guarda en el servidor y se ve en el acceso, el encabezado y el menú.
// Sin logo (o sin conexión para traerlo) se usa el ícono de siempre.

const LOGO = (() => {
  try { return JSON.parse(localStorage.getItem('skycel_logo')) || { tiene: false, version: 0 }; } catch { return { tiene: false, version: 0 }; }
})();

async function cargarLogo() {
  try {
    const r = await fetch('/api/configuracion/logo/info', { signal: AbortSignal.timeout ? AbortSignal.timeout(3000) : undefined });
    if (r.ok) {
      const j = await r.json();
      LOGO.tiene = !!j.tiene;
      LOGO.version = j.version || 0;
      try { localStorage.setItem('skycel_logo', JSON.stringify(LOGO)); } catch { /* sin almacenamiento */ }
    }
  } catch { /* sin conexión: se queda con lo último que se supo */ }
}

/** El logo (imagen) o, si no hay, el ícono por omisión. Si la imagen no carga, vuelve al ícono. */
function logoHtml() {
  return LOGO.tiene
    ? `<img class="logo-img" src="/api/configuracion/logo?v=${LOGO.version}" alt="Logo" onerror="this.parentNode.classList.remove('con-imagen'); this.outerHTML = ic('smartphone');">`
    : ic('smartphone');
}

/** Pone el logo en los lugares fijos de la página (encabezado, menú lateral y acceso). */
function aplicarLogoEnPantalla() {
  document.querySelectorAll('#encabezado .logo, .sidebar-marca .logo, .login-logo').forEach(el => {
    el.classList.toggle('con-imagen', LOGO.tiene);
    el.innerHTML = logoHtml();
  });
}

// ── Login ─────────────────────────────────────────────────────────────────

function pantallaLogin() {
  root.innerHTML = `
    <div class="pantalla-centrada">
      <div class="login-marca">
        <div class="login-logo ${LOGO.tiene ? 'con-imagen' : ''}">${logoHtml()}</div>
        <h1>Skycel</h1>
        <div class="ayuda">Punto de venta e inventario</div>
      </div>
      <div class="tarjeta">
        <label class="obligatorio">Usuario</label>
        <input id="li-user" autocomplete="username" autocapitalize="off">
        <label class="obligatorio">Contraseña</label>
        <input id="li-pass" type="password" autocomplete="current-password">
        <button id="li-btn" class="btn btn-azul">Entrar</button>
      </div>
    </div>`;
  const btn = document.getElementById('li-btn');
  const user = document.getElementById('li-user');
  const pass = document.getElementById('li-pass');
  const intentar = async () => {
    if (!user.value.trim() || !pass.value) return;
    btn.disabled = true;
    btn.innerHTML = '<span class="spinner"></span> Entrando...';
    try {
      const r = await api('POST', '/api/auth/login', { username: user.value.trim(), password: pass.value });
      Sesion.guardar({
        token: r.token, idusuario: r.idusuario, username: r.username, nombreCompleto: r.nombreCompleto,
        rol: r.rol, codti: r.codti, tecnicoEncargado: r.tecnicoEncargado, permisos: r.permisos || undefined,
        // un apoyo (vendedor) cubre la tienda donde lo necesiten: la sucursal con la que trabaja se elige en CADA entrada, no se hereda de su alta
        sucursalPendiente: r.rol === 'VENDEDOR',
      });
      navegar('#/menu');
      actualizarBadgeNotificaciones();
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : (err.message || 'Usuario o contraseña incorrectos'), 'error');
      btn.disabled = false;
      btn.textContent = 'Entrar';
    }
  };
  btn.onclick = intentar;
  pass.addEventListener('keydown', e => { if (e.key === 'Enter') intentar(); });
}

// ── Menú ──────────────────────────────────────────────────────────────────

/** Clase de color por área de trabajo (los iconos del menú y de la barra lateral se tiñen igual). */
function claseGrupo(g) {
  return ({ 'Ventas': 'ventas', 'Inventario': 'inventario', 'Finanzas': 'finanzas', 'Clientes': 'clientes', 'Taller': 'taller', 'Administración': 'admin' })[g] || 'otro';
}
/** Agrupa las tarjetas del menú por área conservando el orden; las sueltas (sin grupo) van al final sin título. */
function gruposDeMenu(items) {
  const grupos = [];
  items.forEach(it => {
    const nombre = it.grupo || '';
    let g = grupos.find(x => x.nombre === nombre);
    if (!g) grupos.push(g = { nombre, items: [] });
    g.items.push(it);
  });
  return grupos;
}

async function pantallaMenu() {
  const s = Sesion.obtener();
  const pend = await Net.cantidadPendiente();
  const err = await Net.cantidadConError();
  const bajoStock = await obtenerBajoStock(s.codti);
  const tarjetas = itemsMenu(s, pend, err, bajoStock);
  const gestor = Sesion.tiene('VENTA_HISTORIAL', 'REPORTES_GERENCIA', 'CAJA_MOVIMIENTOS');
  // Un técnico solo usa traspasos si es el encargado del taller (el servidor tampoco se los permite a los demás)
  const verTraspasos = Sesion.tiene('TRASPASOS') && (s.rol !== 'TECNICO' || s.tecnicoEncargado);
  const personal = Sesion.tiene('VENTA_CREAR');
  const enTaller = Sesion.tiene('TALLER_TRABAJAR');
  const fecha = new Date().toLocaleDateString('es-MX', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
  // Accesos directos del banner: los módulos de uso diario que le tocan a su rol (los demás están en el menú lateral)
  const preferidos = ['Devoluciones', 'Caja', 'Inventario', 'Cuentas por cobrar', 'Clientes', 'Taller', 'Recibir equipo', 'Consultar orden'];
  const atajos = preferidos.map(t => tarjetas.find(x => x.t === t)).filter(Boolean).slice(0, 5);

  const kpis = [];
  if (gestor) kpis.push({ id: 'ventas', c: 'c1', i: 'trending-up', t: 'Ventas de hoy', h: '#/reportes' });
  if (gestor) kpis.push({ id: 'tickets', c: 'c2', i: 'receipt', t: 'Tickets de hoy', h: '#/reportes' });
  kpis.push({ id: 'bajo', c: 'c4', i: 'triangle-alert', t: 'Bajo stock', h: '#/inventario', v: bajoStock == null ? '—' : String(bajoStock) });
  if (verTraspasos) kpis.push({ id: 'traspasos', c: 'c3', i: 'truck', t: 'Traspasos por atender', h: '#/traspasos' });
  if (gestor) kpis.push({ id: 'porpagar', c: 'c4', i: 'shopping-bag', t: 'Por pagar a proveedores', h: '#/compras' });
  if (enTaller) kpis.push({ id: 'taller', c: 'c5', i: 'wrench', t: 'Órdenes en taller', h: '#/taller' });
  if (Sesion.tiene('TAREAS_VER')) kpis.push({ id: 'tareas', c: 'c7', i: 'clipboard-check', t: 'Tareas por hacer hoy', h: '#/tareas' });
  if (Sesion.tiene('TAREAS_ASIGNAR')) kpis.push({ id: 'tarrev', c: 'c5', i: 'eye', t: 'Tareas por revisar', h: '#/tareas' });
  if (pend + err > 0) kpis.push({ id: 'pend', c: 'c6', i: 'cloud-upload', t: 'Por enviar', h: '#/pendientes', v: String(pend + err) });

  root.innerHTML = `
    <section class="banner">
      <div class="banner-fila">
        <div>
          <h1 class="saludo">${saludoDelDia()}, ${escapar((s.nombreCompleto || s.username).split(' ')[0])}</h1>
          <div class="banner-fecha">${escapar(fecha.charAt(0).toUpperCase() + fecha.slice(1))} · <b id="dh-hora">${horaActual()}</b></div>
          ${s.nombreTienda ? `<div class="banner-suc">Sucursal: ${escapar(s.nombreTienda)}</div>` : ''}
        </div>
        ${personal ? `<button id="dh-vender" class="btn btn-vender">${ic('shopping-cart')} Nueva venta</button>` : ''}
      </div>
      ${atajos.length ? `<div class="banner-chips">${atajos.map(a => `<button class="banner-chip" data-h="${a.h}">${a.i}${escapar(a.t)}</button>`).join('')}</div>` : ''}
    </section>
    <div class="kp">
      ${kpis.map(k => `
        <div class="kpi" data-h="${k.h}">
          <b class="${k.c}">${ic(k.i)}</b>
          <small>${k.t}</small>
          <strong id="dk-${k.id}">${k.v ?? '…'}</strong>
        </div>`).join('')}
    </div>
    ${gestor ? `
    <div class="dash-fila">
      <div class="tarjeta">
        <h2>Ventas de los últimos 7 días</h2>
        <div id="dh-grafica"><div class="vacio">Cargando...</div></div>
      </div>
      <div class="tarjeta hero-caja" id="dh-caja">
        <div class="hero-titulo">Saldo de caja</div>
        <div class="hero-monto" id="dh-saldo">…</div>
        <div class="hero-casillas">
          <div class="hero-casilla"><small>Entradas</small><b id="dh-entradas">…</b></div>
          <div class="hero-casilla"><small>Salidas</small><b id="dh-salidas">…</b></div>
        </div>
        <button class="btn btn-chico hero-boton" data-h="#/caja">Ver caja</button>
      </div>
    </div>
    <div class="dash-listas">
      <div class="tarjeta">
        <div class="lista-cab"><h2>Últimas ventas</h2><button class="enlace" data-h="#/reportes">Ver reportes ${ic('chevron-right')}</button></div>
        <div id="dh-ultimas"><div class="vacio">Cargando...</div></div>
      </div>
      <div class="tarjeta">
        <div class="lista-cab"><h2>Productos con bajo stock</h2><button class="enlace" data-h="#/inventario">Ver inventario ${ic('chevron-right')}</button></div>
        <div id="dh-bajos"><div class="vacio">Cargando...</div></div>
      </div>
    </div>` : ''}
    <div class="menu-movil">
    ${gruposDeMenu(tarjetas).map(g => `
      ${g.nombre ? `<h2 class="menu-grupo">${escapar(g.nombre)}</h2>` : ''}
      <div class="rejilla-menu">
        ${g.items.map(t => `
          <div class="boton-menu g-${claseGrupo(t.grupo)}" data-h="${t.h}">
            <span class="icono">${t.i}</span>
            <span class="texto">${t.t}</span>
            ${t.badge ? `<span class="badge">${t.badge}</span>` : ''}
          </div>`).join('')}
      </div>`).join('')}
    </div>`;
  root.querySelectorAll('[data-h]').forEach(b => b.onclick = () => navegar(b.dataset.h));
  // El reloj del banner avanza solo mientras la pantalla siga siendo el Inicio
  const reloj = setInterval(() => {
    const el = document.getElementById('dh-hora');
    if (!el) { clearInterval(reloj); return; }
    el.textContent = horaActual();
  }, 20000);
  const vender = document.getElementById('dh-vender');
  if (vender) vender.onclick = () => navegar('#/pos');

  // Los números se piden aparte y sin bloquear: cada uno falla en silencio (queda "—") si no hay conexión.
  const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
  const codti = s.codti;
  if (gestor && codti != null) {
    (async () => {
      try {
        const ahora = new Date();
        const dias = [];
        for (let i = 6; i >= 0; i--) { const d = new Date(ahora); d.setDate(d.getDate() - i); d.setHours(0, 0, 0, 0); dias.push({ d, clave: fechaLocalISO(d).slice(0, 10), total: 0 }); }
        const ventas = await api('GET', `/api/ventas/tienda/${codti}?desde=${encodeURIComponent(fechaLocalISO(dias[0].d))}&hasta=${encodeURIComponent(fechaLocalISO(ahora))}`);
        let hoyTotal = 0, hoyN = 0;
        ventas.filter(v => v.descripcionEstado !== 'Cancelada').forEach(v => {
          const dia = dias.find(x => x.clave === fechaLocalISO(new Date(v.fechaVenta)).slice(0, 10));
          if (!dia) return;
          dia.total += Number(v.total || 0);
          if (dia === dias[6]) { hoyTotal += Number(v.total || 0); hoyN++; }
        });
        poner('dk-ventas', formatoDinero(hoyTotal));
        poner('dk-tickets', String(hoyN));
        const g = document.getElementById('dh-grafica');
        if (g) g.innerHTML = graficaVentas(dias);
        const ultimas = ventas.filter(v => v.descripcionEstado !== 'Cancelada')
          .sort((a, b) => new Date(b.fechaVenta) - new Date(a.fechaVenta)).slice(0, 5);
        const u = document.getElementById('dh-ultimas');
        if (u) u.innerHTML = ultimas.length ? ultimas.map(v => {
          const cliente = v.nombreCliente || 'Público general';
          const cuando = new Date(v.fechaVenta).toLocaleString('es-MX', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hour12: true }).replace('.', '');
          const meta = [cuando, v.nombreVendedor || v.usernameVendedor, v.descripcionMetodoPago].filter(Boolean).join(' · ');
          return filaLista(cliente, meta, `<span class="fl-monto">${formatoDinero(v.total)}</span>`);
        }).join('') : '<div class="vacio">Aún no hay ventas en esta semana.</div>';
      } catch {
        poner('dk-ventas', '—'); poner('dk-tickets', '—');
        const g = document.getElementById('dh-grafica'); if (g) g.innerHTML = '<div class="vacio">Sin conexión.</div>';
      }
    })();
    (async () => {
      try {
        const cajas = await api('GET', '/api/cajas/tienda/' + codti);
        const idCaja = cajas.find(c => c.esCajaPrincipal)?.idCaja ?? cajas[0]?.idCaja;
        if (idCaja == null) { poner('dh-saldo', 'Sin caja'); poner('dh-entradas', '—'); poner('dh-salidas', '—'); return; }
        const saldo = await api('GET', `/api/cajas/${idCaja}/saldo`);
        poner('dh-saldo', formatoDinero(saldo.saldo));
        poner('dh-entradas', formatoDinero(saldo.totalEntradas));
        poner('dh-salidas', formatoDinero(saldo.totalSalidas));
      } catch { poner('dh-saldo', '—'); poner('dh-entradas', '—'); poner('dh-salidas', '—'); }
    })();
    (async () => {
      const b = document.getElementById('dh-bajos');
      try {
        const bajos = (await api('GET', `/api/productos/tienda/${codti}/bajo-stock`)).slice(0, 5);
        if (b) b.innerHTML = bajos.length ? bajos.map(p => {
          const stock = Number(p.stock || 0);
          const marca = stock <= 0 ? '<span class="pastilla error">Agotado</span>' : `<span class="pastilla reparacion">${stock} ${stock === 1 ? 'pza' : 'pzas'}</span>`;
          return filaLista(p.nombreProductoMaster || p.codpro, p.categoriaPrincipal || p.nombreCategoria || '', marca);
        }).join('') : '<div class="vacio">Todo en existencia suficiente.</div>';
      } catch { if (b) b.innerHTML = '<div class="vacio">Sin conexión.</div>'; }
    })();
    if (verTraspasos) api('GET', `/api/traspasos/tienda/${codti}/pendientes`).then(l => poner('dk-traspasos', String(l.length))).catch(() => poner('dk-traspasos', '—'));
    api('GET', `/api/compras?codti=${codti}&soloActivas=true`)
      .then(l => poner('dk-porpagar', formatoDinero(l.reduce((sum, c) => sum + Number(c.saldoPendiente || 0), 0))))
      .catch(() => poner('dk-porpagar', '—'));
  }
  if (enTaller) api('GET', '/api/ordenes-servicio/taller').then(l => poner('dk-taller', String(l.length))).catch(() => poner('dk-taller', '—'));
  if (Sesion.tiene('TAREAS_VER')) api('GET', `/api/tareas/mias?codti=${codti}`).then(d => {
    const el = document.getElementById('dk-tareas');
    if (!el) return;
    el.textContent = d.atrasadas > 0 ? `${d.pendientes} · ${d.atrasadas} ${d.atrasadas === 1 ? 'atrasada' : 'atrasadas'}` : String(d.pendientes);
    if (d.atrasadas > 0) { el.style.color = '#dc2626'; el.style.fontSize = '16px'; }
  }).catch(() => poner('dk-tareas', '—'));
  if (Sesion.tiene('TAREAS_ASIGNAR')) api('GET', `/api/tareas/revision?codti=${codti}`).then(l => poner('dk-tarrev', String(l.length))).catch(() => poner('dk-tarrev', '—'));
}

/** Gráfica de barras de 7 días (HTML y CSS, sin librerías): total vendido por día; la barra de hoy va resaltada. */
function graficaVentas(dias) {
  const max = Math.max(...dias.map(d => d.total), 1);
  const suma = dias.reduce((a, d) => a + d.total, 0);
  const nombres = dias.map(d => d.d.toLocaleDateString('es-MX', { weekday: 'short', day: 'numeric' }).replace('.', ''));
  return `
    <div class="graf-total-semana">Total de la semana: ${formatoDinero(suma)}</div>
    <div class="barras" role="img" aria-label="Ventas por día de los últimos 7 días">
      ${dias.map((d, i) => `
        <div class="barra-col">
          <span class="barra-val">${d.total > 0 ? formatoDinero(d.total).replace('.00', '') : ''}</span>
          <div class="barra-pista"><div class="barra ${i === 6 ? 'hoy' : ''}" style="height:${Math.max((d.total / max) * 100, d.total > 0 ? 4 : 1).toFixed(1)}%"></div></div>
          <span class="barra-dia ${i === 6 ? 'hoy' : ''}">${i === 6 ? 'Hoy' : escapar(nombres[i])}</span>
        </div>`).join('')}
    </div>`;
}

function saludoDelDia() {
  const h = new Date().getHours();
  return h < 12 ? 'Buenos días' : h < 19 ? 'Buenas tardes' : 'Buenas noches';
}
function horaActual() { return new Date().toLocaleTimeString('es-MX', { hour: '2-digit', minute: '2-digit', hour12: true }); }

/** Cabecera de pantalla como la de JSystem: título grande, subtítulo gris y, a la derecha, las acciones principales. */
function cabeceraPantalla(titulo, subtitulo, acciones) {
  return `<div class="pag-cab"><div><h1>${titulo}</h1>${subtitulo ? `<div class="pag-sub">${subtitulo}</div>` : ''}</div>${acciones ? `<div class="pag-acciones">${acciones}</div>` : ''}</div>`;
}
/** Indicador horizontal (ícono a la izquierda; cifra y nombre a la derecha), como los de Devoluciones y Reportes de JSystem. */
function kpiH(clase, icono, valor, etiqueta, id) {
  return `<div class="kpi-h"><b class="${clase}">${ic(icono)}</b><div><strong${id ? ` id="${id}"` : ''}>${valor}</strong><small>${etiqueta}</small></div></div>`;
}

/** Estado de una cuenta o compra con el color que manda el servidor. */
function pastillaColor(estadoDisplay, estadoColor) {
  return `<span class="pastilla" style="background:${estadoColor}22; color:${estadoColor};">${escapar(estadoDisplay)}</span>`;
}
function textoDias(d) { return d < 0 ? Math.abs(d) + ' días vencida' : 'vence en ' + d + ' días'; }

// ── Turno de caja: abrir al iniciar el día y cerrar con corte ────────────

/**
 * La cuenta del cajón como una suma: fondo inicial + ventas en efectivo + otras entradas (abonos, ingresos) − salidas = efectivo esperado.
 * Debajo, cuántas ventas van y su total con cualquier forma de pago.
 */
function cuentaDelCajon(t) {
  const r = t.resumen;
  let ventasEfectivo = 0, otrasEntradas = 0;
  (r?.movimientos || []).forEach(m => { if (m.tipo !== 1) return; if (m.motivo === 'Venta') ventasEfectivo += Number(m.total); else otrasEntradas += Number(m.total); });
  const nv = r ? r.numVentas : 0;
  const porMetodo = (r?.ventasPorMetodo || []).map(m => `${escapar(m.metodo)} ${formatoDinero(m.total)}`).join(' · ');
  // La cuenta del cajón en una sola línea (el efectivo esperado es la cifra grande de «Saldo en caja», aquí no se repite en una casilla)
  return `
    <div class="ayuda">Efectivo esperado ${formatoDinero(t.efectivoEsperado)} = fondo ${formatoDinero(t.fondoInicial)} + ventas en efectivo ${formatoDinero(ventasEfectivo)} + otras entradas ${formatoDinero(otrasEntradas)} − salidas ${formatoDinero(r?.totalSalidas || 0)}</div>
    <div class="ayuda">${nv === 0 ? 'Sin ventas todavía' : `${nv} ${nv === 1 ? 'venta' : 'ventas'} por ${formatoDinero(r.totalVentas)} en total${porMetodo ? ' · ' + porMetodo : ''}`}${r && r.numAbonos > 0 ? ` · incluye ${r.numAbonos} abono(s) de clientes por ${formatoDinero(r.totalAbonos)}` : ''}</div>`;
}

/** Formulario para abrir la caja con su fondo inicial (sugerido: lo que se dejó al cerrar). */
function formularioAbrirCaja(cont, idCaja, nombreCaja, fondoSugerido, alAbrir) {
  cont.innerHTML = `
    <div class="tarjeta">
      <h2 class="h2-ic">${ic('lock-open')} Abrir ${escapar(nombreCaja)}</h2>
      <div class="ayuda">Cuenta el efectivo que hay en el cajón y captúralo como fondo inicial. Si cambia respecto a lo que el sistema esperaba, la diferencia queda registrada.</div>
      <label class="obligatorio">Fondo inicial</label>
      <input id="tc-fondo" type="number" inputmode="decimal" min="0" step="0.01" value="${Number(fondoSugerido || 0).toFixed(2)}">
      ${fondoSugerido > 0 ? `<div class="ayuda">Sugerido: ${formatoDinero(fondoSugerido)} (lo que se dejó al cerrar).</div>` : ''}
      <div class="grupo-botones">
        <button id="tc-abrir" class="btn btn-azul">${ic('lock-open')} Abrir caja</button>
      </div>
    </div>`;
  const inp = document.getElementById('tc-fondo');
  inp.focus(); inp.select();
  document.getElementById('tc-abrir').onclick = async (e) => {
    const fondo = Number(inp.value);
    if (inp.value === '' || !(fondo >= 0)) { mostrarMensaje(root, 'Escribe el fondo con el que abres (puede ser 0).', 'error'); return; }
    e.target.disabled = true;
    try {
      await api('POST', `/api/cajas/${idCaja}/abrir`, { fondoInicial: fondo });
      cont.innerHTML = '';
      alAbrir();
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

/** Formulario para cerrar la caja: se cuenta el efectivo, se ve la diferencia y se genera el corte. */
function formularioCerrarCaja(cont, idCaja, sesion, alCerrar) {
  const fondoAnterior = Number(sesion.fondoInicial || 0);
  cont.innerHTML = `
    <div class="tarjeta cierre">
      <h2 class="h2-ic">${ic('lock')} Cerrar ${escapar(sesion.nombreCaja)}</h2>
      <div class="ayuda">Son tres pasos y al final se genera el corte.</div>
      <div class="paso">
        <div class="paso-t"><span class="paso-n">1</span> Cuenta el efectivo del cajón</div>
        <div class="ayuda">Cuenta todos los billetes y monedas y escribe el total. El sistema no te dice cuánto debería haber hasta que cierres: así el conteo es honesto.</div>
        <input id="tc-contado" class="campo-grande" type="number" inputmode="decimal" min="0" step="0.01" placeholder="0.00">
      </div>
      <div class="paso">
        <div class="paso-t"><span class="paso-n">2</span> ¿Cuánto se queda en el cajón para mañana?</div>
        <div class="ayuda">Es el fondo con el que abrirá el siguiente turno. Lo demás se retira.</div>
        <input id="tc-sig" class="campo-grande" type="number" inputmode="decimal" min="0" step="0.01" value="${fondoAnterior.toFixed(2)}">
        ${fondoAnterior > 0 ? `<button type="button" id="tc-mismo" class="enlace">Dejar el mismo fondo de hoy (${formatoDinero(fondoAnterior)})</button>` : ''}
      </div>
      <div class="resumen-cierre">
        <div><span class="k">Se retira del cajón</span><strong id="tc-retira" class="v-retira">—</strong></div>
        <div><span class="k">Se queda para mañana</span><strong id="tc-queda">—</strong></div>
      </div>
      <div id="tc-retiro" class="ayuda">Escribe lo que contaste para ver cuánto se retira.</div>
      <div class="paso">
        <div class="paso-t"><span class="paso-n">3</span> Observaciones</div>
        <input id="tc-obs" placeholder="Opcional: por ejemplo, un billete roto o un retiro que no se anotó">
      </div>
      <div class="grupo-botones">
        <button id="tc-cerrar" class="btn btn-azul" disabled>${ic('circle-check')} Cerrar caja y generar corte</button>
      </div>
    </div>`;
  const contado = document.getElementById('tc-contado');
  const sig = document.getElementById('tc-sig');
  const calcular = () => {
    const ret = document.getElementById('tc-retiro');
    const hay = contado.value !== '';
    const f = Number(sig.value || 0), c = Number(contado.value || 0);
    const excede = hay && f > c;
    document.getElementById('tc-retira').textContent = hay && !excede ? formatoDinero(c - f) : '—';
    document.getElementById('tc-queda').textContent = hay && !excede ? formatoDinero(f) : '—';
    ret.textContent = excede ? `El fondo para mañana (${formatoDinero(f)}) no puede ser mayor a lo que contaste (${formatoDinero(c)}).` : (hay ? '' : 'Escribe lo que contaste para ver cuánto se retira.');
    ret.classList.toggle('error-texto', excede);
    document.getElementById('tc-cerrar').disabled = !hay || excede;
  };
  contado.addEventListener('input', calcular);
  sig.addEventListener('input', calcular);
  const mismo = document.getElementById('tc-mismo');
  if (mismo) mismo.onclick = () => { sig.value = fondoAnterior.toFixed(2); calcular(); };
  contado.focus();
  document.getElementById('tc-cerrar').onclick = async (e) => {
    if (contado.value === '') { mostrarMensaje(root, 'Cuenta el efectivo del cajón y escríbelo.', 'error'); return; }
    if (Number(sig.value || 0) > Number(contado.value)) { mostrarMensaje(root, 'El fondo para mañana no puede ser mayor a lo contado.', 'error'); return; }
    if (!confirm('¿Cerrar la caja? Ya no se podrá cobrar hasta abrirla de nuevo.')) return;
    e.target.disabled = true;
    try {
      const corte = await api('POST', `/api/cajas/${idCaja}/cerrar`, {
        efectivoContado: Number(contado.value),
        fondoSiguiente: Number(sig.value || 0),
        observaciones: document.getElementById('tc-obs').value.trim() || null,
      });
      cont.innerHTML = '';
      alCerrar(corte);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

/** Detalle de un corte guardado: lo contado, la diferencia, las ventas por método y los movimientos por motivo. */
async function pantallaCorte(id) {
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let c;
  try { c = await api('GET', '/api/cajas/sesiones/' + id); }
  catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/caja')">Ir a caja</button></div>`;
    return;
  }
  const r = c.resumen;
  const dif = Number(c.diferencia || 0);
  const claseDif = Math.abs(dif) < 0.005 ? 'c3' : (dif > 0 ? 'c4' : 'c6');
  const puedeCorregir = !c.abierta && c.idsesionCaja && SUPERIOR.includes(Sesion.obtener().rol);   // un administrador corrige un cierre equivocado
  root.innerHTML = `
    <button class="enlace" onclick="navegar('#/caja')" style="margin-bottom:6px;">${ic('arrow-left')} Volver a caja</button>
    ${cabeceraPantalla(ic('receipt') + ' Corte #' + c.idsesionCaja, `${escapar(c.nombreCaja)} · ${escapar(c.nombreTienda || '')}`,
      `${puedeCorregir ? `<button id="cr-corregir" class="btn btn-azul">${ic('pencil')} Corregir cierre</button> ` : ''}<button id="cr-imprimir" class="btn btn-gris">${ic('printer')} Imprimir</button>`)}
    ${c.corregidoPor ? `<div class="mensaje info">${ic('pencil')} Corregido por ${escapar(c.corregidoPor)} · ${formatoFecha(c.fechaCorreccion)}${c.contadoOriginal != null ? `. Al cerrar se había contado <strong>${formatoDinero(c.contadoOriginal)}</strong>.` : ''}${c.motivoCorreccion ? '<br>' + escapar(c.motivoCorreccion) : ''}</div>` : ''}
    ${puedeCorregir ? `<div id="cr-form" class="tarjeta oculto">
      <h2>Corregir el cierre</h2>
      <p class="ayuda">Solo cambian lo contado, la diferencia y lo que queda para mañana. Lo que el sistema esperaba (${formatoDinero(c.efectivoEsperado)}) y las ventas y movimientos del turno no cambian. Queda registrado quién lo corrigió, por qué y lo que decía antes. Si el faltante ya se descontó en la nómina, ahí mismo se regulariza (se ajusta el descuento o, si ya se pagó, la diferencia va a la nómina abierta).</p>
      <div class="dos-cols">
        <div><label class="obligatorio">Efectivo contado (lo que había de verdad)</label><input id="cr-contado" type="number" min="0" step="0.01" inputmode="decimal" data-moneda value="${Number(c.efectivoContado || 0).toFixed(2)}"></div>
        <div><label>Se dejó para mañana</label><input id="cr-fondo" type="number" min="0" step="0.01" inputmode="decimal" data-moneda value="${Number(c.fondoSiguiente || 0).toFixed(2)}"></div>
      </div>
      <p id="cr-resultado" class="ayuda" style="font-weight:700;"></p>
      <label class="obligatorio">Motivo de la corrección</label><input id="cr-motivo" maxlength="255" placeholder="Por ejemplo: se contó mal el billete de $500">
      <label>Observaciones del corte</label><textarea id="cr-obs" maxlength="1000">${escapar(c.observaciones || '')}</textarea>
      <div class="grupo-botones" style="margin-top:8px;"><button id="cr-guardar" class="btn btn-verde">Guardar corrección</button><button id="cr-cancelar" class="btn btn-gris">Cancelar</button></div>
    </div>` : ''}
    ${c.modificadaDespuesDelCierre ? '<div class="mensaje info">Después de cerrar entraron movimientos con fecha de este turno (por ejemplo ventas hechas sin conexión). Este corte conserva lo que se contó al cerrar.</div>' : ''}
    <div class="kp-h">
      ${kpiH('c1', 'banknote', formatoDinero(c.efectivoEsperado), c.abierta ? 'Efectivo esperado ahora' : 'Efectivo esperado')}
      ${c.abierta ? '' : kpiH('c3', 'circle-check', formatoDinero(c.efectivoContado), 'Efectivo contado')}
      ${c.abierta ? '' : kpiH(claseDif, 'triangle-alert', formatoDinero(dif), 'Diferencia')}
      ${c.abierta ? '' : kpiH('c5', 'lock', formatoDinero(c.fondoSiguiente), 'Se dejó para mañana')}
    </div>
    <div class="tarjeta">
      <h2>Información del turno</h2>
      <div class="detalle-fila"><span class="k">Abrió</span><span class="v">${escapar(primerNombre(c.usuarioApertura))} · ${formatoFecha(c.fechaApertura)}</span></div>
      ${c.abierta ? '' : `<div class="detalle-fila"><span class="k">Cerró</span><span class="v">${escapar(primerNombre(c.usuarioCierre))} · ${formatoFecha(c.fechaCierre)}</span></div>`}
      <div class="detalle-fila"><span class="k">Fondo inicial</span><span class="v">${formatoDinero(c.fondoInicial)}</span></div>
      ${c.abierta ? '' : `<div class="detalle-fila"><span class="k">Retirado al cerrar</span><span class="v">${formatoDinero(c.retiroCierre)}</span></div>`}
      ${c.observaciones ? `<div class="detalle-fila"><span class="k">Observaciones</span><span class="v">${escapar(c.observaciones)}</span></div>` : ''}
    </div>
    ${r ? `
    <div class="dos-cols">
      <div class="tarjeta">
        <h2>Ventas (${r.numVentas}) · ${formatoDinero(r.totalVentas)}</h2>
        ${(r.ventasPorMetodo || []).length ? r.ventasPorMetodo.map(m => `<div class="detalle-fila"><span class="k">${escapar(m.metodo)} (${m.cantidad})</span><span class="v">${formatoDinero(m.total)}</span></div>`).join('') : '<div class="vacio">Sin ventas.</div>'}
        ${r.ventasCanceladas ? `<div class="ayuda">${r.ventasCanceladas} venta(s) cancelada(s) no se cuentan.</div>` : ''}
        <div class="detalle-fila"><span class="k">Abonos de clientes (${r.numAbonos})</span><span class="v">${formatoDinero(r.totalAbonos)}</span></div>
      </div>
      <div class="tarjeta">
        <h2>Movimientos de efectivo</h2>
        ${(r.movimientos || []).length ? r.movimientos.map(m => `<div class="detalle-fila"><span class="k">${m.tipo === 1 ? '+' : '−'} ${escapar(m.motivo)} (${m.cantidad})</span><span class="v ${m.tipo === 1 ? 'monto-ok' : 'monto-rojo'}">${formatoDinero(m.total)}</span></div>`).join('') : '<div class="vacio">Sin movimientos.</div>'}
        <div class="detalle-fila"><span class="k"><strong>Total entradas</strong></span><span class="v monto-ok">${formatoDinero(r.totalEntradas)}</span></div>
        <div class="detalle-fila"><span class="k"><strong>Total salidas</strong></span><span class="v monto-rojo">${formatoDinero(r.totalSalidas)}</span></div>
      </div>
    </div>` : ''}`;
  document.getElementById('cr-imprimir').onclick = () => window.print();
  if (puedeCorregir) {
    const form = document.getElementById('cr-form');
    const mostrarResultado = () => {
      const contado = Number(document.getElementById('cr-contado').value || 0);
      const fondo = Number(document.getElementById('cr-fondo').value || 0);
      const d = contado - Number(c.efectivoEsperado || 0);
      const el = document.getElementById('cr-resultado');
      el.textContent = fondo > contado ? `El fondo para mañana (${formatoDinero(fondo)}) no puede ser mayor a lo contado (${formatoDinero(contado)}).`
        : `Quedaría una diferencia de ${formatoDinero(d)} y se retirarían ${formatoDinero(contado - fondo)}.`;
      el.style.color = fondo > contado ? '#dc2626' : (Math.abs(d) < 0.005 ? '#059669' : '#b45309');
    };
    document.getElementById('cr-corregir').onclick = () => { form.classList.toggle('oculto'); mostrarResultado(); };
    document.getElementById('cr-cancelar').onclick = () => form.classList.add('oculto');
    ['cr-contado', 'cr-fondo'].forEach(i => document.getElementById(i).addEventListener('input', mostrarResultado));
    document.getElementById('cr-guardar').onclick = async (ev) => {
      const contado = Number(document.getElementById('cr-contado').value);
      const fondo = Number(document.getElementById('cr-fondo').value);
      const motivo = document.getElementById('cr-motivo').value.trim();
      if (document.getElementById('cr-contado').value === '' || !(contado >= 0)) { mostrarMensaje(root, 'Indica el efectivo contado.', 'error'); return; }
      if (!(fondo >= 0) || fondo > contado) { mostrarMensaje(root, 'El fondo para mañana no puede ser mayor a lo contado.', 'error'); return; }
      if (!motivo) { mostrarMensaje(root, 'Escribe el motivo de la corrección.', 'error'); return; }
      ev.currentTarget.disabled = true;
      try {
        const resp = await api('PATCH', `/api/cajas/sesiones/${id}/cierre`, { efectivoContado: contado, fondoSiguiente: fondo, motivo, observaciones: document.getElementById('cr-obs').value.trim() });
        await pantallaCorte(id);
        if (resp && resp.avisoNomina) mostrarMensaje(root, 'Nómina: ' + resp.avisoNomina, 'ok');
      } catch (err) {
        ev.currentTarget.disabled = false;
        mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      }
    };
  }
  // Encargados y administradores revisan qué se vendió y qué movimientos de efectivo hubo, uno por uno
  if (c.idsesionCaja && Sesion.tiene('CAJA_MOVIMIENTOS')) {
    root.insertAdjacentHTML('beforeend', `<div class="tarjeta" id="cr-auditoria">
      <h2>Ventas y movimientos del turno</h2>
      <div class="ayuda" style="margin-bottom:10px;">Cada venta con lo que se llevó el cliente (equipos con su IMEI, al contado o con PayJoy) y cada movimiento de efectivo con su nota.</div>
      <button id="cr-ver-detalle" class="btn btn-azul">${ic('search')} Ver ventas y movimientos</button>
    </div>`);
    document.getElementById('cr-ver-detalle').onclick = () => cargarAuditoriaCorte(c.idsesionCaja, document.getElementById('cr-auditoria'), puedeCorregir);
  }
}

/** El detalle de un turno para auditarlo: ventas con sus artículos, equipos vendidos y movimientos con su nota. */
async function cargarAuditoriaCorte(idsesion, cont, puedeCorregir) {
  cont.innerHTML = '<h2>Ventas y movimientos del turno</h2><div class="vacio">Cargando...</div>';
  let d;
  try { d = await api('GET', '/api/cajas/sesiones/' + idsesion + '/detalle'); }
  catch (err) { cont.innerHTML = `<h2>Ventas y movimientos del turno</h2><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`; return; }
  const ventas = d.ventas || [], movs = d.movimientos || [], eq = d.equipos || {};
  const completadas = ventas.filter(v => v.completada);
  const entradas = movs.filter(m => m.tipo === 1 && m.origen !== 'TURNO').reduce((t, m) => t + m.monto, 0);
  const salidas = movs.filter(m => m.tipo === 2 && m.origen !== 'TURNO').reduce((t, m) => t + m.monto, 0);
  cont.innerHTML = `
    <h2>Ventas y movimientos del turno</h2>
    <div class="kp-h">
      ${kpiH('c1', 'receipt', completadas.length + ' · ' + formatoDinero(completadas.reduce((t, v) => t + v.total, 0)), 'Ventas' + (ventas.length > completadas.length ? ' (' + (ventas.length - completadas.length) + ' cancelada(s))' : ''))}
      ${kpiH('c3', 'smartphone', (eq.contado || 0) + ' al contado · ' + (eq.payjoy || 0) + ' PayJoy', 'Equipos vendidos')}
      ${kpiH(d.ventasConAlerta ? 'c6' : 'c3', d.ventasConAlerta ? 'triangle-alert' : 'circle-check', String(d.ventasConAlerta || 0), 'Ventas por revisar')}
    </div>
    <div class="grupo-botones" style="margin:10px 0;">
      <button class="btn btn-chico btn-azul" data-vista="ventas">Ventas (${ventas.length})</button>
      <button class="btn btn-chico btn-gris" data-vista="equipos">Equipos (${(eq.contado || 0) + (eq.payjoy || 0)})</button>
      <button class="btn btn-chico btn-gris" data-vista="movs">Movimientos (${movs.length})</button>
    </div>
    <div id="cr-vista"></div>`;

  const vista = document.getElementById('cr-vista');
  const filtros = { soloEquipos: false, porRevisar: false, conCanceladas: true, mov: 'todos' };

  const lineaArt = a => `<div class="detalle-fila"><span class="k">${a.cantidad > 1 ? a.cantidad + ' × ' : ''}${escapar(a.nombre)}${a.imei ? ' · IMEI ' + escapar(a.imei) : ''}
      ${a.equipo ? (a.payjoy ? ' <strong>[PayJoy · enganche ' + formatoDinero(a.enganche || 0) + (a.plazoMeses ? ' · ' + a.plazoMeses + ' meses' : '') + ']</strong>' : ' <strong>[al contado]</strong>') : ''}
      ${a.regalo ? ' · regalo' : ''}${a.promocion ? ' · promoción de equipo' : ''}${a.precioAutorizado ? ' · descuento autorizado' : ''}</span><span class="v">${formatoDinero(a.importe)}</span></div>`;

  function dibujarVentas() {
    const lista = ventas.filter(v => (filtros.conCanceladas || v.completada) && (!filtros.porRevisar || v.alerta) && (!filtros.soloEquipos || (v.articulos || []).some(a => a.equipo)));
    vista.innerHTML = `
      <div class="grupo-botones" style="margin-bottom:8px;">
        <label class="chk"><input type="checkbox" id="cf-eq" ${filtros.soloEquipos ? 'checked' : ''}> Solo con equipos</label>
        <label class="chk"><input type="checkbox" id="cf-rev" ${filtros.porRevisar ? 'checked' : ''}> Solo por revisar</label>
        <label class="chk"><input type="checkbox" id="cf-can" ${filtros.conCanceladas ? 'checked' : ''}> Mostrar canceladas</label>
      </div>
      ${lista.length === 0 ? '<div class="vacio">No hay ventas con ese filtro.</div>' : lista.map(v => `
        <details class="cr-venta${v.alerta ? ' cr-alerta' : ''}${v.completada ? '' : ' cr-cancelada'}">
          <summary><span><strong>#${v.idventa}</strong> · ${formatoFecha(v.fecha)} · ${escapar(v.vendedor || '')}</span>
            <span>${escapar(v.metodo)} · <strong>${formatoDinero(v.total)}</strong>${v.alerta ? ' ⚠' : ''}${v.completada ? '' : ' · cancelada'}</span></summary>
          ${v.alerta ? `<div class="mensaje error">${escapar(v.alerta)}.</div>` : ''}
          <div class="detalle-fila"><span class="k">Cliente</span><span class="v">${escapar(v.cliente || 'Mostrador')}</span></div>
          ${(v.articulos || []).map(lineaArt).join('')}
          ${(v.pagos || []).length ? `<div class="detalle-fila"><span class="k">Cómo se pagó</span><span class="v">${v.pagos.map(p => escapar(p.metodo) + ' ' + formatoDinero(p.monto)).join(' · ')}</span></div>` : ''}
          ${v.completada ? `<div class="detalle-fila"><span class="k">Efectivo registrado en la caja</span><span class="v">${formatoDinero(v.efectivoEnCaja)}</span></div>` : ''}
          ${v.sinConexion ? '<div class="ayuda">Se hizo sin conexión y llegó después.</div>' : ''}
          ${v.observaciones ? `<div class="ayuda">Nota: ${escapar(v.observaciones)}</div>` : ''}
        </details>`).join('')}`;
    document.getElementById('cf-eq').onchange = e => { filtros.soloEquipos = e.target.checked; dibujarVentas(); };
    document.getElementById('cf-rev').onchange = e => { filtros.porRevisar = e.target.checked; dibujarVentas(); };
    document.getElementById('cf-can').onchange = e => { filtros.conCanceladas = e.target.checked; dibujarVentas(); };
  }

  function dibujarEquipos() {
    const filas = [];
    for (const v of completadas) for (const a of (v.articulos || [])) if (a.equipo) filas.push({ v, a });
    vista.innerHTML = filas.length === 0 ? '<div class="vacio">En este turno no se vendió ningún equipo.</div>' : `
      <div class="ayuda" style="margin-bottom:8px;">Los que no son PayJoy deben tener su pago en la caja: compáralos con los movimientos de efectivo.</div>
      ${filas.map(({ v, a }) => `<div class="tarjeta-mini">
        <div class="detalle-fila"><span class="k">${formatoFecha(v.fecha)} · venta #${v.idventa} · ${escapar(v.vendedor || '')}</span><span class="v">${formatoDinero(a.precioUnitario)}</span></div>
        <div class="detalle-fila"><span class="k">${escapar(a.nombre)} · IMEI ${escapar(a.imei || '')}</span>
          <span class="v">${a.payjoy ? 'PayJoy · enganche ' + formatoDinero(a.enganche || 0) + (a.plazoMeses ? ' · ' + a.plazoMeses + ' meses' : '') : 'Al contado (' + escapar(v.metodo) + ')'}</span></div>
      </div>`).join('')}`;
  }

  function dibujarMovs() {
    const pasa = m => filtros.mov === 'todos' || (filtros.mov === 'mano' && m.origen === 'OTRO') || (filtros.mov === 'ventas' && m.origen === 'VENTA')
      || (filtros.mov === 'abonos' && m.origen === 'ABONO') || (filtros.mov === 'turno' && m.origen === 'TURNO');
    const lista = movs.filter(pasa);
    const e = lista.filter(m => m.tipo === 1).reduce((t, m) => t + m.monto, 0), sa = lista.filter(m => m.tipo === 2).reduce((t, m) => t + m.monto, 0);
    vista.innerHTML = `
      <div class="grupo-botones" style="margin-bottom:8px;align-items:center;">
        <select id="cf-mov">
          <option value="todos">Todos</option><option value="mano">Los que registró una persona</option><option value="ventas">Efectivo de ventas</option>
          <option value="abonos">Abonos de clientes</option><option value="turno">Fondo y retiro del turno</option>
        </select>
        <span class="ayuda">${lista.length} movimientos · entradas ${formatoDinero(e)} · salidas ${formatoDinero(sa)} (${(entradas - salidas) >= 0 ? '' : '−'}${formatoDinero(Math.abs(entradas - salidas))} de neto del turno)</span>
      </div>
      ${puedeCorregir ? `<div class="grupo-botones" style="margin-bottom:8px;"><button type="button" id="mv-agregar" class="btn btn-azul btn-chico">${ic('plus')} Agregar movimiento</button></div>
        <div class="ayuda" style="margin-bottom:8px;">Solo se cambian los movimientos que registró una persona (no las ventas, los abonos ni el fondo y el retiro del turno). El efectivo esperado y la diferencia del corte se recalculan, y si el faltante ya estaba en la nómina, la nómina se ajusta.</div>
        <div id="mv-form" class="tarjeta oculto"></div>` : ''}
      ${lista.length === 0 ? '<div class="vacio">No hay movimientos de este tipo.</div>' : lista.map(m => `<div class="detalle-fila">
        <span class="k">${formatoFecha(m.fecha)} · ${escapar(m.motivo)}${m.usuario ? ' · ' + escapar(m.usuario) : ''}${m.observaciones ? ' · ' + escapar(m.observaciones) : ''}</span>
        <span class="v ${m.tipo === 1 ? 'monto-ok' : 'monto-rojo'}">${m.tipo === 1 ? '+' : '−'}${formatoDinero(m.monto)}${puedeCorregir && m.editable ? ` <button type="button" class="btn btn-gris btn-chico mv-cambiar" data-id="${m.idmovimiento}">Cambiar</button> <button type="button" class="btn btn-gris btn-chico mv-quitar" data-id="${m.idmovimiento}">Quitar</button>` : ''}</span></div>`).join('')}`;
    const sel = document.getElementById('cf-mov');
    sel.value = filtros.mov;
    sel.onchange = () => { filtros.mov = sel.value; dibujarMovs(); };
    if (puedeCorregir) {
      document.getElementById('mv-agregar').onclick = () => formularioMovimiento(null);
      vista.querySelectorAll('.mv-cambiar').forEach(b => b.onclick = () => formularioMovimiento(movs.find(m => String(m.idmovimiento) === b.dataset.id)));
      vista.querySelectorAll('.mv-quitar').forEach(b => b.onclick = async () => {
        const m = movs.find(x => String(x.idmovimiento) === b.dataset.id);
        const porque = (prompt(`¿Por qué se quita ${m.tipo === 1 ? 'la entrada' : 'la salida'} «${m.motivo}» de ${formatoDinero(m.monto)}?`) || '').trim();
        if (!porque) return;
        b.disabled = true;
        try { aplicarCambioDeCorte(await api('DELETE', `/api/cajas/sesiones/${idsesion}/movimientos/${m.idmovimiento}?motivo=${encodeURIComponent(porque)}`)); }
        catch (err) { b.disabled = false; mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
      });
    }
  }

  /** Cuando el cambio sale bien se vuelve a dibujar el corte (ya recalculado) y se cuenta qué pasó, nómina incluida. */
  async function aplicarCambioDeCorte(resp) {
    await pantallaCorte(idsesion);
    mostrarMensaje(root, `Corte corregido: efectivo esperado ${formatoDinero(resp.efectivoEsperado)}, diferencia ${formatoDinero(resp.diferencia)}.${resp.avisoNomina ? ' Nómina: ' + resp.avisoNomina : ''}`, 'ok');
  }

  /** Agregar (m == null) o cambiar un movimiento manual del corte. */
  async function formularioMovimiento(m) {
    const caja = document.getElementById('mv-form');
    caja.classList.remove('oculto');
    caja.innerHTML = '<div class="vacio">Cargando motivos...</div>';
    let motivos = [];
    // lo que registran la apertura y el cierre del turno (fondo, ajuste, retiro) conserva su motivo: solo se cambia su monto
    const deTurno = !!m && m.origen === 'TURNO';
    try { motivos = (await api('GET', '/api/motivos-caja')).filter(x => deTurno ? x.nombre === m.motivo : !x.delSistema); }
    catch (err) { caja.innerHTML = `<div class="mensaje error">${escapar(err.message)}</div>`; return; }
    const esRetiro = deTurno && m.motivo === 'Retiro por cierre de caja';
    caja.innerHTML = `<h2>${m ? 'Cambiar movimiento' : 'Agregar un movimiento que faltó registrar en este turno'}</h2>
      <label class="obligatorio">Motivo</label>
      <select id="mv-motivo"${deTurno ? ' disabled' : ''}><option value="">Elige el motivo</option>${motivos.map(x => `<option value="${x.idmotivo}" data-tipo="${x.tipoMov}"${m && x.nombre === m.motivo ? ' selected' : ''}>${escapar(x.nombre)} (${x.tipoMov === 1 ? 'entrada' : 'salida'})</option>`).join('')}</select>
      <label class="obligatorio">Monto</label>
      <input id="mv-monto" type="number" min="0.01" step="0.01" inputmode="decimal" data-moneda value="${m ? Number(m.monto).toFixed(2) : ''}">
      <label>Nota</label>
      <input id="mv-nota" maxlength="500" placeholder="Opcional: por ejemplo, la orden o el folio" value="${m && m.observaciones && !m.observaciones.startsWith('[') ? escapar(m.observaciones) : ''}">
      <label class="obligatorio">Motivo de la corrección</label>
      <input id="mv-porque" maxlength="255" placeholder="Por qué se corrige el corte">
      <p id="mv-efecto" class="ayuda" style="font-weight:700;"></p>
      <div class="grupo-botones"><button type="button" id="mv-guardar" class="btn btn-verde">Guardar</button><button type="button" id="mv-cancelar" class="btn btn-gris">Cancelar</button></div>`;
    const efecto = () => {
      const op = document.getElementById('mv-motivo').selectedOptions[0];
      const monto = Number(document.getElementById('mv-monto').value);
      document.getElementById('mv-efecto').textContent = esRetiro && monto > 0
        ? 'Lo que se retira cambia lo que queda en la caja para mañana (lo contado menos el retiro). El esperado y la diferencia del corte no cambian.'
        : op && op.value && monto > 0
        ? (op.dataset.tipo === '1' ? 'Es una ENTRADA: el efectivo esperado del corte sube ' : 'Es una SALIDA: el efectivo esperado del corte baja ') + formatoDinero(monto) + '.' : '';
    };
    document.getElementById('mv-motivo').onchange = efecto;
    document.getElementById('mv-monto').oninput = efecto;
    efecto();
    document.getElementById('mv-cancelar').onclick = () => { caja.classList.add('oculto'); caja.innerHTML = ''; };
    document.getElementById('mv-guardar').onclick = async (ev) => {
      const idmotivo = Number(document.getElementById('mv-motivo').value);
      const monto = Number(document.getElementById('mv-monto').value);
      const porque = document.getElementById('mv-porque').value.trim();
      if (!idmotivo) { mostrarMensaje(root, 'Elige el motivo del movimiento.', 'error'); return; }
      if (!(monto > 0)) { mostrarMensaje(root, 'Escribe un monto mayor a cero.', 'error'); return; }
      if (!porque) { mostrarMensaje(root, 'Escribe por qué se corrige el corte.', 'error'); return; }
      const cuerpo = { idmotivo, monto, observaciones: document.getElementById('mv-nota').value.trim() || null, motivoCorreccion: porque };
      ev.currentTarget.disabled = true;
      try {
        aplicarCambioDeCorte(m ? await api('PUT', `/api/cajas/sesiones/${idsesion}/movimientos/${m.idmovimiento}`, cuerpo)
                               : await api('POST', `/api/cajas/sesiones/${idsesion}/movimientos`, cuerpo));
      } catch (err) { ev.currentTarget.disabled = false; mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
    };
  }

  const vistas = { ventas: dibujarVentas, equipos: dibujarEquipos, movs: dibujarMovs };
  cont.querySelectorAll('[data-vista]').forEach(b => b.onclick = () => {
    cont.querySelectorAll('[data-vista]').forEach(x => { x.classList.toggle('btn-azul', x === b); x.classList.toggle('btn-gris', x !== b); });
    vistas[b.dataset.vista]();
  });
  dibujarVentas();
}

/** Fila de lista con círculo de color e inicial (Inicio: últimas ventas, productos con bajo stock). */
function filaLista(titulo, meta, derecha) {
  const t = String(titulo || '?');
  let n = 0;
  for (const c of t) n = (n * 31 + c.charCodeAt(0)) % 5;
  return `<div class="fila-lista">
    <span class="avatar av${n}">${escapar(t.trim().charAt(0).toUpperCase())}</span>
    <div class="fl-cuerpo"><div class="fl-nombre">${escapar(t)}</div>${meta ? `<div class="fl-meta">${escapar(meta)}</div>` : ''}</div>
    ${derecha}
  </div>`;
}

// ── Recepción de equipo ──────────────────────────────────────────────────

/** El tiempo estimado de la orden en horas: el número escrito por su unidad (horas o días). */
function rcHorasEstimadas() {
  return Math.floor(Number(document.getElementById('rc-horas').value)) * Number(document.getElementById('rc-unidad').value);
}

async function pantallaRecepcion() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('ORDEN_RECIBIR')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para recibir equipos.</div>'; return; }

  root.innerHTML = `
    ${cabeceraPantalla(ic('inbox') + ' Recibir equipo', 'Registra el equipo que el cliente deja para reparación')}
    <div class="dos-cols sin-span">
    <div class="tarjeta">
      <div id="rc-tienda"></div>

      <h2 style="margin-top:4px;">Cliente</h2>
      <div class="segmentado">
        <button id="rc-seg-existente" class="activo">Ya es cliente</button>
        <button id="rc-seg-nuevo">Cliente nuevo</button>
      </div>
      <div id="rc-cliente-existente">
        <label class="obligatorio">Teléfono</label>
        <div class="fila">
          <input id="rc-tel-buscar" inputmode="tel" placeholder="10 dígitos">
          <button id="rc-buscar-btn" class="btn btn-azul btn-chico" style="flex:0 0 auto;">Buscar</button>
        </div>
        <div id="rc-cliente-encontrado" class="ayuda"></div>
      </div>
      <div id="rc-cliente-nuevo" class="oculto">
        <label class="obligatorio">Nombre completo</label>
        <input id="rc-cli-nombre">
        <label class="obligatorio">Teléfono</label>
        <input id="rc-cli-tel" inputmode="tel">
      </div>

    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Equipo</h2>
      <div class="fila">
        <div>
          <label class="obligatorio">Marca</label>
          <input id="rc-marca" placeholder="Samsung, Apple...">
        </div>
        <div>
          <label class="obligatorio">Modelo</label>
          <input id="rc-modelo" placeholder="A54, iPhone 13...">
        </div>
      </div>
      <label>IMEI o serie</label>
      <input id="rc-imei" placeholder="Opcional">
      <div id="rc-garantias"></div>
      <label>Accesorios que deja</label>
      <input id="rc-accesorios" placeholder="Chip, funda, cargador... (opcional)">
      <label>Estado físico</label>
      <textarea id="rc-estado-fisico" placeholder="Golpes, rayones, daños visibles (opcional)"></textarea>
      <label>Revisión rápida del equipo</label>
      ${selectoresRevision('rc-rev')}
      <p class="ayuda">Marca lo que funciona y lo que no al recibirlo: queda constancia para cuando se entregue.</p>
      <label>Código de desbloqueo</label>
      <input id="rc-codigo" maxlength="80" autocomplete="off" placeholder="PIN, contraseña o patrón (opcional)">
      <label class="obligatorio">Falla reportada</label>
      <textarea id="rc-falla" placeholder="Lo que dice el cliente que tiene"></textarea>
      <label class="obligatorio">Tiempo estimado</label>
      <div class="fila" style="align-items:center;">
        <input id="rc-horas" type="number" inputmode="numeric" min="1" max="720" value="3" style="max-width:120px;">
        <select id="rc-unidad" style="max-width:120px;"><option value="1">horas</option><option value="24">días</option></select>
      </div>
      <div id="rc-entrega" class="ayuda"></div>
      <div id="rc-tecnico-cont"></div>

    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Anticipo</h2>
      <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
        <input type="checkbox" id="rc-anticipo-chk" style="width:auto;"> El cliente deja un anticipo
      </label>
      <div id="rc-anticipo-cont" class="oculto">
        <label class="obligatorio">Monto</label>
        <input id="rc-anticipo-monto" type="number" inputmode="decimal" min="0" step="0.01">
        <label class="obligatorio">Método</label>
        <select id="rc-anticipo-metodo">
          <option value="1">Efectivo</option>
          <option value="2">Tarjeta</option>
          <option value="3">Transferencia</option>
        </select>
        <div id="rc-anticipo-folio-cont" class="oculto">
          <label>Folio del voucher / rastreo</label>
          <input id="rc-anticipo-folio">
        </div>
      </div>

      <button id="rc-btn" class="btn btn-verde">Recibir equipo</button>
    </div>
    </div>`;

  // Tienda
  const contTienda = document.getElementById('rc-tienda');
  let tiendaSel = s.codti;
  if (SUPERIOR.includes(s.rol)) {
    contTienda.innerHTML = `<label class="obligatorio">Sucursal</label><select id="rc-codti"><option>Cargando...</option></select>`;
    try {
      const tiendas = await api('GET', '/api/tiendas');
      const sel = document.getElementById('rc-codti');
      sel.innerHTML = tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
      sel.onchange = () => { tiendaSel = Number(sel.value); cargarTecnicos(); };
      tiendaSel = tiendas[0]?.codti ?? s.codti;
    } catch {
      contTienda.innerHTML = `<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión). Se recibirá en tu sucursal.</div>`;
      tiendaSel = s.codti;
    }
  } else {
    contTienda.innerHTML = `<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>`;
  }

  // Técnico (solo ROOT/ADMIN pueden asignarlo al recibir)
  const contTecnico = document.getElementById('rc-tecnico-cont');
  async function cargarTecnicos() {
    if (!SUPERIOR.includes(s.rol)) return;
    contTecnico.innerHTML = `<label>Técnico asignado</label><select id="rc-tecnico"><option value="">Sin asignar (lo asigna el técnico encargado)</option></select>`;
    try {
      const tecnicos = await api('GET', '/api/usuarios/tecnicos' + (tiendaSel ? '?codti=' + tiendaSel : ''));
      const sel = document.getElementById('rc-tecnico');
      for (const t of tecnicos) sel.insertAdjacentHTML('beforeend', `<option value="${t.idusuario}">${escapar(t.nombreCompleto)}${t.tecnicoEncargado ? ' (encargado)' : ''}</option>`);
    } catch { /* sin conexión: se deja sin asignar */ }
  }
  cargarTecnicos();

  // Cliente: existente / nuevo
  const segExistente = document.getElementById('rc-seg-existente');
  const segNuevo = document.getElementById('rc-seg-nuevo');
  const bloqueExistente = document.getElementById('rc-cliente-existente');
  const bloqueNuevo = document.getElementById('rc-cliente-nuevo');
  let clienteEncontrado = null;
  segExistente.onclick = () => { segExistente.classList.add('activo'); segNuevo.classList.remove('activo'); bloqueExistente.classList.remove('oculto'); bloqueNuevo.classList.add('oculto'); };
  segNuevo.onclick = () => { segNuevo.classList.add('activo'); segExistente.classList.remove('activo'); bloqueNuevo.classList.remove('oculto'); bloqueExistente.classList.add('oculto'); clienteEncontrado = null; };

  document.getElementById('rc-buscar-btn').onclick = async () => {
    const tel = document.getElementById('rc-tel-buscar').value.trim();
    const out = document.getElementById('rc-cliente-encontrado');
    if (!tel) return;
    out.textContent = 'Buscando...';
    try {
      const c = await api('GET', '/api/clientes/telefono/' + encodeURIComponent(tel));
      clienteEncontrado = c;
      out.innerHTML = `${ic('circle-check')} <strong>${escapar(c.nombreCompleto)}</strong>`;
      revisarGarantias();
    } catch (err) {
      clienteEncontrado = null;
      out.innerHTML = err.network
        ? ic('circle-alert') + ' Sin conexión: pasa a "Cliente nuevo" y captura nombre y teléfono; se enlazará al enviarse.'
        : `${ic('triangle-alert')} No se encontró. Usa "Cliente nuevo".`;
    }
  };

  // ¿Regresa por una garantía? Se revisa con el teléfono del cliente y con el IMEI en cuanto se capturan
  const revisarGarantias = () => avisarGarantiasVigentes(document.getElementById('rc-garantias'),
    !bloqueNuevo.classList.contains('oculto') ? document.getElementById('rc-cli-tel').value.trim() : (clienteEncontrado?.telefono || ''),
    document.getElementById('rc-imei').value.trim());
  document.getElementById('rc-imei').addEventListener('change', revisarGarantias);
  document.getElementById('rc-cli-tel').addEventListener('change', revisarGarantias);

  // Anticipo
  const chkAnticipo = document.getElementById('rc-anticipo-chk');
  const contAnticipo = document.getElementById('rc-anticipo-cont');
  chkAnticipo.onchange = () => contAnticipo.classList.toggle('oculto', !chkAnticipo.checked);
  const selMetodo = document.getElementById('rc-anticipo-metodo');
  negocioAceptaTarjeta().then(ok => { if (!ok) selMetodo.querySelector('option[value="2"]')?.remove(); });
  // «Se le promete para el ...»: las horas a partir de ahora
  const pintarEntrega = () => {
    const h = rcHorasEstimadas();
    const el = document.getElementById('rc-entrega');
    el.textContent = h >= 1 && h <= 720
      ? 'Se le promete para el ' + new Date(Date.now() + h * 3600000).toLocaleString('es-MX', { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hour12: true }) : '';
  };
  document.getElementById('rc-horas').addEventListener('input', pintarEntrega);
  document.getElementById('rc-unidad').addEventListener('change', pintarEntrega);
  pintarEntrega();
  selMetodo.onchange = () => document.getElementById('rc-anticipo-folio-cont').classList.toggle('oculto', selMetodo.value === '1');

  montarPatron(document.getElementById('rc-codigo'));

  // Enviar
  const btn = document.getElementById('rc-btn');
  btn.onclick = async () => {
    const marca = document.getElementById('rc-marca').value.trim();
    const modelo = document.getElementById('rc-modelo').value.trim();
    const falla = document.getElementById('rc-falla').value.trim();
    if (!marca || !modelo || !falla) { mostrarMensaje(root, 'Marca, modelo y falla reportada son obligatorios.', 'error'); return; }

    const esNuevo = !bloqueNuevo.classList.contains('oculto');
    let idcliente = null, clienteNombre = null, clienteTelefono = null;
    if (esNuevo) {
      clienteNombre = document.getElementById('rc-cli-nombre').value.trim();
      clienteTelefono = document.getElementById('rc-cli-tel').value.trim();
      if (!clienteNombre || !clienteTelefono) { mostrarMensaje(root, 'Captura nombre y teléfono del cliente nuevo.', 'error'); return; }
    } else {
      if (!clienteEncontrado) { mostrarMensaje(root, 'Busca al cliente por teléfono, o usa "Cliente nuevo".', 'error'); return; }
      idcliente = clienteEncontrado.idcliente;
    }

    const codti = SUPERIOR.includes(s.rol) ? Number(document.getElementById('rc-codti')?.value || tiendaSel) : undefined;
    const idTecnicoSel = document.getElementById('rc-tecnico')?.value;

    const horasEstimadas = rcHorasEstimadas();
    if (!(horasEstimadas >= 1 && horasEstimadas <= 720)) { mostrarMensaje(root, 'Indica el tiempo estimado: de 1 a 720 horas (hasta 30 días).', 'error'); return; }
    const payload = {
      codti,
      idcliente,
      clienteNombre, clienteTelefono,
      marca, modelo,
      imei: document.getElementById('rc-imei').value.trim() || null,
      accesoriosDejados: document.getElementById('rc-accesorios').value.trim() || null,
      estadoFisico: document.getElementById('rc-estado-fisico').value.trim() || null,
      fallaReportada: falla,
      checklist: leerRevision('rc-rev'),
      codigoDesbloqueo: document.getElementById('rc-codigo').value.trim() || null,
      horasEstimadas: horasEstimadas,
      idTecnico: idTecnicoSel ? Number(idTecnicoSel) : null,
      claveOffline: uuid(),
    };
    if (chkAnticipo.checked) {
      const monto = Number(document.getElementById('rc-anticipo-monto').value);
      if (!monto || monto <= 0) { mostrarMensaje(root, 'Indica el monto del anticipo.', 'error'); return; }
      payload.anticipo = {
        monto,
        metodoPago: Number(selMetodo.value),
        folioOperacion: document.getElementById('rc-anticipo-folio')?.value.trim() || null,
      };
    }

    btn.disabled = true;
    btn.innerHTML = '<span class="spinner"></span> Enviando...';
    try {
      const orden = await api('POST', '/api/ordenes-servicio', payload);
      mostrarMensaje(root, `Equipo recibido: folio ${orden.folio}`, 'ok');
      setTimeout(() => navegar('#/orden/' + orden.idorden), 700);
    } catch (err) {
      if (err.network) {
        // Sin conexión: se guarda en este dispositivo con folio y fecha provisionales
        payload.folioLocal = 'WEB-' + Math.random().toString(16).slice(2, 8).toUpperCase();
        payload.fechaRecepcion = fechaLocalISO(new Date());
        await DB.put('recepciones_pendientes', {
          clave: payload.claveOffline,
          payload,
          estado: 'pendiente',
          creado: new Date().toISOString(),
          resumen: `${marca} ${modelo}`,
          clienteResumen: esNuevo ? clienteNombre : clienteEncontrado.nombreCompleto,
        });
        actualizarBarraConexion();
        mostrarMensaje(root, `Sin conexión: se guardó en este dispositivo (folio provisional ${payload.folioLocal}). Se enviará solo cuando vuelva la conexión.`, 'info');
        setTimeout(() => navegar('#/pendientes'), 900);
      } else if (err.auth) {
        mostrarMensaje(root, 'La sesión expiró. Inicia sesión de nuevo y vuelve a recibir el equipo.', 'error');
        setTimeout(() => navegar('#/login'), 1200);
      } else {
        mostrarMensaje(root, err.message, 'error');
        btn.disabled = false;
        btn.textContent = 'Recibir equipo';
      }
    }
  };
}

// ── Revisión del equipo al recibirlo ──────────────────────────────────────

/** Los puntos de la revisión (iguales a los del servidor: OrdenChecklist). */
const REVISION_PUNTOS = [['enciende', 'Enciende'], ['pantalla', 'Pantalla y táctil'], ['botones', 'Botones'], ['camaras', 'Cámaras'],
  ['audio', 'Bocina y micrófono'], ['carga', 'Carga'], ['senal', 'Señal y Wi-Fi'], ['humedad', 'Sin rastros de humedad']];
const REVISION_VALORES = { OK: 'Bien', FALLA: 'Falla', SIN_PROBAR: 'No se pudo probar' };

/** Un selector por punto (en blanco = no se revisó). {@code prefijo} da los id: prefijo-enciende, prefijo-pantalla... */
/**
 * Patrón de desbloqueo de un celular: nueve puntos (1 al 9, de izquierda a derecha y de arriba abajo) que se unen con el dedo.
 * Se guarda en el código de desbloqueo como «Patrón: 1-5-9-8».
 */
function leerPatron(codigo) {
  const m = /^\s*patr[oó]n\s*:\s*(.+)$/i.exec(codigo || '');
  if (!m) return [];
  const pts = [];
  for (const p of m[1].split(/[-\s,]+/)) {
    const n = Number(p);
    if (!Number.isInteger(n) || n < 1 || n > 9) return [];
    if (!pts.includes(n)) pts.push(n);
  }
  return pts;
}
function dibujoPatron(pts, lado = 150) {
  const x = (i) => 20 + 30 * ((i - 1) % 3), y = (i) => 20 + 30 * Math.floor((i - 1) / 3);
  const lineas = pts.slice(1).map((p, k) => `<line x1="${x(pts[k])}" y1="${y(pts[k])}" x2="${x(p)}" y2="${y(p)}" stroke="#2563eb" stroke-width="2.5" stroke-linecap="round"/>`).join('');
  const puntos = Array.from({ length: 9 }, (_, k) => k + 1).map(i => `<circle cx="${x(i)}" cy="${y(i)}" r="${pts[0] === i ? 6 : 4.5}" fill="${pts.includes(i) ? '#2563eb' : '#94a3b8'}"/>`
    + `<text x="${x(i) + 7}" y="${y(i) - 5}" font-size="7" fill="#475569">${i}</text>`).join('');
  return `<svg viewBox="0 0 100 100" width="${lado}" height="${lado}" style="background:#f1f5f9;border-radius:12px;">${lineas}${puntos}</svg>`;
}
/** Pone debajo del campo un botón que abre el tablero para dibujar el patrón; al soltar escribe «Patrón: …» en el campo. */
function montarPatron(input) {
  const cont = document.createElement('div');
  cont.innerHTML = `<button type="button" class="enlace pt-abrir">Dibujar patrón</button>
    <div class="pt-tablero oculto" style="margin-top:6px;">
      <svg class="pt-svg" viewBox="0 0 100 100" width="220" height="220" style="background:#f1f5f9;border-radius:12px;touch-action:none;display:block;"></svg>
      <p class="ayuda">Toca el primer punto y arrastra sin soltar por los demás (mínimo 4).</p>
      <button type="button" class="enlace pt-borrar">Borrar patrón</button>
    </div>`;
  input.insertAdjacentElement('afterend', cont);
  const svg = cont.querySelector('.pt-svg');
  const x = (i) => 20 + 30 * ((i - 1) % 3), y = (i) => 20 + 30 * Math.floor((i - 1) / 3);
  let pts = [], trazando = false;
  const pintar = (cursor) => {
    const lineas = pts.slice(1).map((p, k) => `<line x1="${x(pts[k])}" y1="${y(pts[k])}" x2="${x(p)}" y2="${y(p)}" stroke="#2563eb" stroke-width="2.5" stroke-linecap="round"/>`).join('');
    const elastico = trazando && cursor && pts.length ? `<line x1="${x(pts[pts.length - 1])}" y1="${y(pts[pts.length - 1])}" x2="${cursor.x}" y2="${cursor.y}" stroke="#93c5fd" stroke-width="2.5" stroke-linecap="round"/>` : '';
    const puntos = Array.from({ length: 9 }, (_, k) => k + 1).map(i => `<circle cx="${x(i)}" cy="${y(i)}" r="${pts[0] === i ? 6 : 4.5}" fill="${pts.includes(i) ? '#2563eb' : '#94a3b8'}"/>`).join('');
    svg.innerHTML = lineas + elastico + puntos;
  };
  const mcd = (a, b) => b === 0 ? a : mcd(b, a % b);
  const tocar = (c) => {
    for (let i = 1; i <= 9; i++) {
      if (pts.includes(i) || Math.hypot(c.x - x(i), c.y - y(i)) > 10) continue;
      if (pts.length) {
        const a = pts[pts.length - 1] - 1, b = i - 1;
        const dr = Math.floor(b / 3) - Math.floor(a / 3), dc = (b % 3) - (a % 3), g = mcd(Math.abs(dr), Math.abs(dc));
        for (let k = 1; k < g; k++) {   // los puntos por los que pasa la línea recta también cuentan, como en el celular
          const medio = (Math.floor(a / 3) + dr / g * k) * 3 + (a % 3) + dc / g * k + 1;
          if (!pts.includes(medio)) pts.push(medio);
        }
      }
      pts.push(i);
      return;
    }
  };
  const punto = (e) => { const r = svg.getBoundingClientRect(); return { x: (e.clientX - r.left) / r.width * 100, y: (e.clientY - r.top) / r.height * 100 }; };
  svg.onpointerdown = (e) => { e.preventDefault(); svg.setPointerCapture(e.pointerId); pts = []; trazando = true; tocar(punto(e)); pintar(punto(e)); };
  svg.onpointermove = (e) => { if (!trazando) return; tocar(punto(e)); pintar(punto(e)); };
  svg.onpointerup = () => {
    trazando = false;
    pintar();
    if (pts.length >= 4) input.value = 'Patrón: ' + pts.join('-');
    else if (pts.length) { pts = []; pintar(); }
  };
  cont.querySelector('.pt-abrir').onclick = () => {
    const t = cont.querySelector('.pt-tablero');
    t.classList.toggle('oculto');
    if (!t.classList.contains('oculto')) { pts = leerPatron(input.value); pintar(); }
  };
  cont.querySelector('.pt-borrar').onclick = () => { pts = []; pintar(); input.value = ''; };
  pintar();
}

function selectoresRevision(prefijo, valores) {
  const v = valores || {};
  return `<div class="revision-grid">${REVISION_PUNTOS.map(([k, t]) => `
    <label class="revision-punto"><span>${escapar(t)}</span>
      <select id="${prefijo}-${k}"><option value="">—</option>${Object.entries(REVISION_VALORES).map(([val, txt]) => `<option value="${val}"${v[k] === val ? ' selected' : ''}>${txt}</option>`).join('')}</select>
    </label>`).join('')}</div>`;
}

/** Lo marcado en esos selectores: {punto: valor}; {} si no se marcó nada. */
function leerRevision(prefijo) {
  const r = {};
  for (const [k] of REVISION_PUNTOS) {
    const v = document.getElementById(`${prefijo}-${k}`)?.value;
    if (v) r[k] = v;
  }
  return r;
}

/** La revisión como etiquetas de colores; vacío si no se hizo. */
function etiquetasRevision(checklist) {
  const c = checklist || {};
  const puntos = REVISION_PUNTOS.filter(([k]) => c[k]);
  if (!puntos.length) return '';
  const texto = (k, t) => k === 'humedad' && c[k] === 'FALLA' ? 'Con rastros de humedad' : `${t}: ${REVISION_VALORES[c[k]] || c[k]}`;
  return `<div class="revision-etiquetas">${puntos.map(([k, t]) => `<span class="rev-${c[k].toLowerCase().replace('_', '-')}">${escapar(texto(k, t))}</span>`).join('')}</div>`;
}

/** Lo mismo en texto plano, para el comprobante impreso. */
function textoRevision(checklist) {
  const c = checklist || {};
  return REVISION_PUNTOS.filter(([k]) => c[k]).map(([k, t]) => k === 'humedad' && c[k] === 'FALLA' ? 'Con rastros de humedad' : `${t}: ${REVISION_VALORES[c[k]] || c[k]}`).join(' · ');
}

/** La pastilla de estado de una orden: una reparación detenida por una pieza se ve distinta. */
function pastillaOrden(o) {
  if (o.estado === 1 && !o.idTecnico) return '<span class="pastilla por-tomar">' + ic('hourglass') + ' Por tomar</span>';
  if (o.noQuedoMotivo && o.estado === 3) return '<span class="pastilla cancelada" title="' + escapar(o.noQuedoMotivoDisplay || '') + '">' + ic('circle-x') + ' Sin reparación</span>';
  if (o.regresoPendiente) return '<span class="pastilla espera" title="Está reparado y sigue en el taller: falta que regrese a la sucursal">' + ic('truck') + ' Lista · en el taller</span>';
  if (o.esperaMotivo) return '<span class="pastilla espera" title="' + escapar(o.esperaMotivo) + '">' + ic('hourglass') + ' Esperando refacción</span>';
  return pastillaEstado(o.estadoDisplay);
}

// ── Taller ────────────────────────────────────────────────────────────────

async function pantallaTaller() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('TALLER_TRABAJAR')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver el taller.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('wrench') + ' Taller', 'Órdenes abiertas en reparación y por entregar', `<button class="btn btn-gris" onclick="navegar('#/consultar')">${ic('search')} Historial</button>`)}
    <div class="kp-h">
      ${kpiH('c5', 'hourglass', '…', 'Por tomar', 'ta-k-tomar')}
      ${kpiH('c4', 'wrench', '…', 'En reparación', 'ta-k-rep')}
      ${kpiH('c6', 'hourglass', '…', 'Esperando refacción', 'ta-k-espera')}
      ${kpiH('c3', 'circle-check', '…', 'Listas para entrega', 'ta-k-lista')}
    </div>
    <div class="tarjeta iv-filtros"><div id="ta-lista"><div class="vacio">Cargando...</div></div></div>`;
  const cont = document.getElementById('ta-lista');
  try {
    const ordenes = await api('GET', '/api/ordenes-servicio/taller');
    const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = String(v); };
    poner('ta-k-tomar', ordenes.filter(o => o.estado === 1 && !o.idTecnico).length);
    poner('ta-k-rep', ordenes.filter(o => o.estadoDisplay === 'En reparación' && !o.esperaMotivo).length);
    poner('ta-k-espera', ordenes.filter(o => o.esperaMotivo).length);
    poner('ta-k-lista', ordenes.filter(o => o.estadoDisplay === 'Lista para entrega').length);
    if (ordenes.length === 0) { cont.innerHTML = '<div class="vacio">No hay órdenes abiertas.</div>'; return; }
    cont.innerHTML = tablaOrdenes(ordenes, s);
    cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/orden/' + el.dataset.id));
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor: el taller solo se puede consultar en línea.' : err.message)}</div>`;
  }
}

/** Órdenes de servicio: tabla en escritorio y tarjetas en celular; un clic abre la orden. */
function tablaOrdenes(ordenes, s) {
  const estado = pastillaOrden;
  return `
    <div class="tabla-cont"><table class="tabla">
      <thead><tr><th>Folio</th><th>Ingreso</th>${SUPERIOR.includes(s.rol) || s.tecnicoEncargado ? '<th>Sucursal</th>' : ''}<th>Cliente</th><th>Equipo</th><th>Falla reportada</th><th>Técnico</th><th>Promesa</th><th>Estado</th></tr></thead>
      <tbody>${ordenes.map(o => `
        <tr data-id="${o.idorden}">
          <td>${escapar(o.folio)}</td><td>${formatoFecha(o.fechaIngreso)}</td>${SUPERIOR.includes(s.rol) || s.tecnicoEncargado ? `<td>${escapar(o.nombreTienda || '')}</td>` : ''}
          <td class="tabla-nombre">${escapar(o.nombreCliente)}</td>
          <td>${escapar(o.marca)} ${escapar(o.modelo)}</td>
          <td class="celda-corta" title="${escapar(o.fallaReportada || '')}">${escapar(o.fallaReportada || '')}</td>
          <td>${o.idTecnico ? escapar(o.nombreTecnico) : 'Sin técnico'}</td>
          <td>${escapar(o.fechaPromesa || '—')}</td>
          <td>${estado(o)}${insigniaGarantia(o)}</td>
        </tr>`).join('')}</tbody>
    </table></div>
    <div class="inv-tarjetas">${ordenes.map(o => itemOrden(o, s)).join('')}</div>`;
}

function itemOrden(o, s) {
  return `
    <div class="orden-item" data-id="${o.idorden}">
      <div class="orden-cab">
        <span class="orden-folio">${escapar(o.folio)}</span>
        <span>${pastillaOrden(o)}${insigniaGarantia(o)}</span>
      </div>
      <div class="orden-equipo">${escapar(o.marca)} ${escapar(o.modelo)}</div>
      <div class="orden-cliente">${escapar(o.nombreCliente)} · ${escapar(o.nombreTienda)}</div>
      <div class="orden-meta">
        <span class="orden-fecha">${formatoFecha(o.fechaIngreso)}</span>
        <span style="font-size:12px; color:var(--gris);">${o.idTecnico ? ic('user') + escapar(o.nombreTecnico) : 'Sin técnico'}</span>
      </div>
    </div>`;
}

// ── Consultar ─────────────────────────────────────────────────────────────

async function pantallaConsultar() {
  const s = Sesion.obtener();
  const todas = SUPERIOR.includes(s.rol) || s.tecnicoEncargado;   // el taller atiende a todas las sucursales
  root.innerHTML = `
    ${cabeceraPantalla(ic('search') + ' Consultar orden', todas ? 'Historial de reparaciones de todas las sucursales' : 'Historial de reparaciones de tu sucursal')}
    <div class="tarjeta iv-filtros">
      <div class="buscador buscar-ic">${ic('search')}<input id="co-folio" placeholder="Folio, cliente, teléfono, equipo o IMEI" autocomplete="off">
        <button id="co-btn" class="btn btn-azul btn-chico">Buscar</button></div>
      <div class="chips" id="co-chips">
        ${[['todas', 'Todas'], ['abiertas', 'Abiertas'], ['entregadas', 'Entregadas'], ['garantia', 'En garantía'], ['canceladas', 'Canceladas']]
    .map(([k, t], i) => `<button type="button" class="chip${i === 0 ? ' activo' : ''}" data-f="${k}">${t}</button>`).join('')}
      </div>
      <div id="co-resultado"></div>
    </div>
    <div class="tarjeta">
      <h2 id="co-titulo">Órdenes recientes</h2>
      <div id="co-lista"><div class="vacio">Cargando...</div></div>
    </div>`;

  const cont = document.getElementById('co-lista');
  const out = document.getElementById('co-resultado');
  const input = document.getElementById('co-folio');
  const TOPE = 60;
  let ordenes = [];
  let filtro = 'todas';

  const coincide = (o, q) => !q || [o.folio, o.folioLocal, o.nombreCliente, o.telefonoCliente, o.marca + ' ' + o.modelo, o.imei]
    .some(v => v && quitarAcentos(String(v)).toLowerCase().includes(q));
  const delFiltro = (o) => filtro === 'abiertas' ? o.estado <= 3 : filtro === 'entregadas' ? o.estado === 4
    : filtro === 'canceladas' ? o.estado === 5 : filtro === 'garantia' ? insigniaGarantia(o) !== '' : true;

  const pintar = () => {
    const q = quitarAcentos(input.value.trim()).toLowerCase();
    const lista = ordenes.filter(o => delFiltro(o) && coincide(o, q));
    document.getElementById('co-titulo').textContent = q || filtro !== 'todas' ? `Resultados (${lista.length})` : 'Órdenes recientes';
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">No hay órdenes que coincidan.</div>'; return; }
    cont.innerHTML = tablaOrdenes(lista.slice(0, TOPE), s)
      + (lista.length > TOPE ? `<div class="ayuda">Mostrando ${TOPE} de ${lista.length}: escribe más datos para afinar.</div>` : '');
    cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/orden/' + el.dataset.id));
  };

  // «Buscar»: si el folio no está en la lista (otra sucursal), se pide al servidor
  const buscar = async () => {
    const folio = input.value.trim().toUpperCase();
    out.innerHTML = '';
    pintar();
    if (!/^OS-\d+$/.test(folio) || ordenes.some(o => o.folio === folio)) return;
    out.innerHTML = '<div class="vacio">Buscando...</div>';
    try {
      const o = await api('GET', '/api/ordenes-servicio/folio/' + encodeURIComponent(folio));
      out.innerHTML = itemOrden(o, s);
      out.querySelector('.orden-item').onclick = () => navegar('#/orden/' + o.idorden);
    } catch (err) {
      out.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  };
  document.getElementById('co-btn').onclick = buscar;
  input.addEventListener('keydown', e => { if (e.key === 'Enter') buscar(); });
  input.addEventListener('input', () => { out.innerHTML = ''; pintar(); });
  document.querySelectorAll('#co-chips .chip').forEach(b => b.onclick = () => {
    filtro = b.dataset.f;
    document.querySelectorAll('#co-chips .chip').forEach(x => x.classList.toggle('activo', x === b));
    pintar();
  });

  try {
    if (!todas && !s.codti) { cont.innerHTML = '<div class="vacio">Escribe el folio y toca «Buscar».</div>'; return; }
    ordenes = await api('GET', todas ? '/api/ordenes-servicio/todas' : '/api/ordenes-servicio/tienda/' + s.codti);
    pintar();
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

// ── Equipos listos que nadie recoge ───────────────────────────────────────

async function pantallaPorRecoger() {
  const s = Sesion.obtener();
  root.innerHTML = `
    ${cabeceraPantalla(ic('package-check') + ' Equipos por recoger', 'Reparaciones listas que siguen en la tienda: recuérdaselo al cliente por WhatsApp')}
    <div class="tarjeta"><div id="pr-lista"><div class="vacio">Cargando...</div></div></div>`;
  const cont = document.getElementById('pr-lista');
  const todas = SUPERIOR.includes(s.rol) || s.tecnicoEncargado;
  const cargar = async () => {
    try {
      const ordenes = await api('GET', '/api/ordenes-servicio/por-recoger' + (todas ? '' : '?codti=' + s.codti));
      if (!ordenes.length) { cont.innerHTML = '<div class="vacio">No hay equipos listos esperando al cliente.</div>'; return; }
      const nivel = (d) => d >= 30 ? 'rojo' : d >= 7 ? 'ambar' : 'ok';
      cont.innerHTML = `<div class="tabla-cont" style="display:block;"><table class="tabla">
        <thead><tr><th>Folio</th><th>Cliente</th><th>Equipo</th>${todas ? '<th>Sucursal</th>' : ''}<th>Días sin recoger</th><th>Último recordatorio</th><th>Por pagar</th><th></th></tr></thead>
        <tbody>${ordenes.map(o => `<tr>
          <td><button class="enlace pr-abrir" data-id="${o.idorden}">${escapar(o.folio)}</button></td>
          <td class="tabla-nombre">${escapar(o.nombreCliente)}<div class="ayuda">${escapar(o.telefonoCliente || 'Sin teléfono')}</div></td>
          <td>${escapar(o.marca)} ${escapar(o.modelo)}</td>${todas ? `<td>${escapar(o.nombreTienda)}</td>` : ''}
          <td><span class="dias-${nivel(o.diasListaSinRecoger)}">${o.diasListaSinRecoger} día${o.diasListaSinRecoger === 1 ? '' : 's'}${o.diasListaSinRecoger >= 30 ? ' · pasó el plazo' : ''}</span></td>
          <td>${o.ultimoRecordatorio ? formatoFecha(o.ultimoRecordatorio) : '<span class="ayuda">Ninguno</span>'}</td>
          <td>${formatoDinero(o.saldo)}</td>
          <td><button class="btn btn-verde btn-chico pr-avisar" data-id="${o.idorden}">${ic('message-circle')} ${o.diasListaSinRecoger >= 7 || o.ultimoRecordatorio ? 'Recordar' : 'Avisar'}</button></td>
        </tr>`).join('')}</tbody></table></div>`;
      cont.querySelectorAll('.pr-abrir').forEach(b => b.onclick = () => navegar('#/orden/' + b.dataset.id));
      cont.querySelectorAll('.pr-avisar').forEach(b => b.onclick = async () => {
        const o = ordenes.find(x => String(x.idorden) === b.dataset.id);
        const ventana = window.open('', '_blank');   // se abre ya, por el clic, para que el navegador no lo bloquee
        try {
          const r = await api('POST', `/api/ordenes-servicio/${o.idorden}/aviso-whatsapp?tipo=${o.diasListaSinRecoger >= 7 || o.ultimoRecordatorio ? 'RECORDATORIO' : 'LISTA'}`);
          if (ventana) ventana.location.href = r.url; else window.location.href = r.url;
          mostrarMensaje(root, `Mensaje «${r.tipoDisplay}» listo en WhatsApp. Pulsa enviar allá.`, 'ok');
          cargar();
        } catch (err) { if (ventana) ventana.close(); mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
      });
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  };
  cargar();
}

// ── Reporte de tiempos del taller ─────────────────────────────────────────

/** Horas como «6 h» o, si pasan de dos días, «3.5 días». */
function textoHoras(h) {
  if (h == null) return '—';
  return h >= 48 ? (Math.round(h / 24 * 10) / 10) + ' días' : (Math.round(h * 10) / 10) + ' h';
}

async function pantallaReporteTaller() {
  const s = Sesion.obtener();
  const iso = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  const hoy = new Date(), hace30 = new Date(Date.now() - 29 * 86400000);
  const todas = SUPERIOR.includes(s.rol) || s.tecnicoEncargado;
  root.innerHTML = `
    ${cabeceraPantalla(ic('chart-column') + ' Reporte del taller', 'Cuánto tarda cada reparación y qué va retrasado')}
    <div class="tarjeta iv-filtros">
      <div class="fila">
        <div><label>Desde</label><input type="date" id="rp-desde" value="${iso(hace30)}"></div>
        <div><label>Hasta</label><input type="date" id="rp-hasta" value="${iso(hoy)}"></div>
        ${todas ? `<div><label>Sucursal</label><select id="rp-tienda"><option value="">Todas</option></select></div>` : ''}
      </div>
      <div class="grupo-botones" style="margin-top:8px;"><button id="rp-ver" class="btn btn-azul">Ver reporte</button></div>
    </div>
    <div id="rp-resultado"><div class="vacio">Cargando...</div></div>`;
  if (todas) {
    try {
      const tiendas = await api('GET', '/api/tiendas');
      document.getElementById('rp-tienda').insertAdjacentHTML('beforeend', tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join(''));
    } catch { /* sin lista de sucursales: queda «Todas» */ }
  }
  const cont = document.getElementById('rp-resultado');
  const ver = async () => {
    const q = new URLSearchParams({ desde: document.getElementById('rp-desde').value, hasta: document.getElementById('rp-hasta').value });
    const codti = todas ? document.getElementById('rp-tienda').value : s.codti;
    if (codti) q.set('codti', codti);
    cont.innerHTML = '<div class="vacio">Calculando...</div>';
    try {
      const r = await api('GET', '/api/ordenes-servicio/reporte?' + q);
      const pct = r.porcentajeATiempo == null ? '—' : r.porcentajeATiempo + '%';
      cont.innerHTML = `
        <div class="kp-h">
          ${kpiH('c1', 'inbox', r.recibidas, 'Equipos recibidos')}
          ${kpiH('c3', 'circle-check', r.entregadas, 'Entregados')}
          ${kpiH('c4', 'clock', textoHoras(r.promedioHorasTaller), 'Tiempo promedio de taller')}
          ${kpiH('c5', 'check-check', pct, 'Listos a tiempo')}
        </div>
        <div class="tarjeta"><h2>Resumen</h2>
          <div class="detalle-fila"><span class="k">Terminadas (llegaron a «lista»)</span><span class="v">${r.terminadas}</span></div>
          <div class="detalle-fila"><span class="k">Del ingreso a la entrega</span><span class="v">${textoHoras(r.promedioHorasHastaEntrega)}</span></div>
          <div class="detalle-fila"><span class="k">Cumplieron la fecha prometida</span><span class="v">${r.aTiempo} de ${r.conFechaPrometida}</span></div>
          <div class="detalle-fila"><span class="k">Canceladas</span><span class="v">${r.canceladas}</span></div>
          <div class="detalle-fila"><span class="k">Abiertas del periodo</span><span class="v">${r.abiertas}</span></div>
          <div class="detalle-fila"><span class="k">Esperaron una refacción</span><span class="v">${r.conEsperaDeRefaccion} (promedio ${textoHoras(r.promedioHorasEsperandoRefaccion)})</span></div>
          <div class="detalle-fila"><span class="k">Esperando refacción ahora</span><span class="v">${r.esperandoRefaccionAhora}</span></div>
          <div class="detalle-fila"><span class="k">Listas sin recoger hoy</span><span class="v">${r.listasSinRecoger}${r.listasMasDe30Dias ? ` (${r.listasMasDe30Dias} con más de 30 días)` : ''}</span></div>
          <p class="ayuda">El tiempo de taller no cuenta las horas que la reparación estuvo detenida esperando una pieza.</p>
        </div>
        <div class="tarjeta"><h2>Retrasadas</h2>${r.retrasadas.length ? `<div class="tabla-cont" style="display:block;"><table class="tabla">
          <thead><tr><th>Folio</th><th>Equipo</th><th>Cliente</th><th>Técnico</th><th>Retraso</th></tr></thead>
          <tbody>${r.retrasadas.map(x => `<tr><td>${escapar(x.folio)}</td><td>${escapar(x.equipo)}</td><td>${escapar(x.cliente || '')}</td><td>${escapar(x.tecnico || 'Sin técnico')}</td>
            <td>${textoHoras(x.horasDeRetraso)}${x.esperandoRefaccion ? ' · espera refacción' : ''}</td></tr>`).join('')}</tbody></table></div>`
          : '<div class="vacio">Ninguna reparación abierta pasó su fecha prometida.</div>'}</div>
        <div class="tarjeta"><h2>Por técnico</h2>${r.porTecnico.length ? `<div class="tabla-cont" style="display:block;"><table class="tabla">
          <thead><tr><th>Técnico</th><th>Terminadas</th><th>Tiempo promedio</th><th>A tiempo</th></tr></thead>
          <tbody>${r.porTecnico.map(x => `<tr><td>${escapar(x.tecnico)}</td><td>${x.terminadas}</td><td>${textoHoras(x.promedioHorasTaller)}</td><td>${x.aTiempo} de ${x.conFechaPrometida}</td></tr>`).join('')}</tbody></table></div>`
          : '<div class="vacio">Sin reparaciones terminadas en el periodo.</div>'}</div>`;
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  };
  document.getElementById('rp-ver').onclick = ver;
  ver();
}

// ── Detalle de orden ──────────────────────────────────────────────────────

async function pantallaOrdenDetalle(id) {
  const s = Sesion.obtener();
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let o;
  try {
    o = await api('GET', '/api/ordenes-servicio/' + id);
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/menu')">Ir al inicio</button></div>`;
    return;
  }

  const puedeTrabajar = Sesion.tiene('TALLER_TRABAJAR') && (SUPERIOR.includes(s.rol) || s.tecnicoEncargado || (s.rol === 'TECNICO' && o.idTecnico === s.idusuario));
  const esTecnicoLibre = s.rol === 'TECNICO' && !o.idTecnico && o.estado === 1;
  const puedeResponder = Sesion.tiene('ORDEN_RECIBIR');   // quien atiende al cliente registra su respuesta
  const viva = o.estado === 1 || o.estado === 2;
  const puedeLineas = puedeTrabajar && viva;              // agregar o quitar servicios y refacciones
  const puedeRegalo = SUPERIOR.includes(s.rol);           // un regalo ($0) solo lo autoriza un administrador
  // Las refacciones salen del inventario del taller de la orden; sin técnico asignado, el del técnico que cotiza; si no, la sucursal de la orden
  const codtiInventario = o.codtiTaller != null ? o.codtiTaller : (s.rol === 'TECNICO' && s.codti != null ? s.codti : o.codti);
  const lineas = o.lineas || [];

  /** Cuadro de la cotización: qué falta del cliente y qué botones corresponden. */
  const cuadroAutorizacion = () => {
    const a = o.autorizacionEstado;
    if (a == null) {
      if (!(viva && puedeTrabajar && lineas.length)) return '';
      return `<div class="tarjeta"><h2>Cotización</h2>
        <p class="ayuda">Cuando termines de cotizar, pide la autorización del cliente: no se podrá marcar la orden como lista hasta que la dé.</p>
        <div class="grupo-botones"><button id="au-pedir" class="btn btn-azul">${ic('clipboard-check')} Pedir autorización al cliente</button></div></div>`;
    }
    if (a === 1) {
      return `<div class="tarjeta" style="border-left:5px solid #d97706;"><h2>${ic('hourglass')} Esperando respuesta del cliente</h2>
        <p>${o.autorizacionTotalPrevio != null ? `El precio cambió de <strong>${formatoDinero(o.autorizacionTotalPrevio)}</strong> a <strong>${formatoDinero(o.autorizacionTotal)}</strong>.` : `Total cotizado: <strong>${formatoDinero(o.autorizacionTotal)}</strong>.`}
        Avísale por WhatsApp o llámale y registra qué respondió.</p>
        ${puedeResponder && viva ? `<div class="grupo-botones" style="flex-wrap:wrap;">
          <button id="au-si" class="btn btn-verde">${ic('circle-check')} El cliente autorizó</button>
          <button id="au-no" class="btn btn-rojo">${ic('circle-x')} No autorizó</button></div>
          <div id="au-form" class="oculto" style="margin-top:10px;">
            <label>¿Cómo respondió?</label>
            <select id="au-medio"><option value="EN_PERSONA">En persona</option><option value="LLAMADA">Por llamada</option><option value="WHATSAPP">Por WhatsApp</option><option value="OTRO">Otro</option></select>
            <label>Nota (opcional)</label><input id="au-nota" maxlength="200" placeholder="Por ejemplo: pidió que no se cambie la batería">
            <div class="grupo-botones" style="margin-top:8px;"><button id="au-guardar" class="btn btn-azul">Guardar respuesta</button></div>
          </div>` : ''}</div>`;
    }
    const quien = `${escapar(o.autorizacionPor || '')}${o.autorizacionMedio ? ' · ' + ({ EN_PERSONA: 'en persona', LLAMADA: 'por llamada', WHATSAPP: 'por WhatsApp', OTRO: 'otro medio' }[o.autorizacionMedio] || '') : ''} · ${formatoFecha(o.autorizacionFecha)}`;
    return a === 2
      ? `<div class="tarjeta" style="border-left:5px solid #15803d;"><h2>${ic('circle-check')} Autorizada por el cliente</h2>
          <p>Total autorizado: <strong>${formatoDinero(o.autorizacionTotal)}</strong>.</p><p class="ayuda">${quien}${o.autorizacionNota ? '<br>' + escapar(o.autorizacionNota) : ''}</p></div>`
      : `<div class="tarjeta" style="border-left:5px solid #dc2626;"><h2>${ic('circle-x')} El cliente no autorizó</h2>
          <p>No se puede terminar ni entregar así: cancela la orden o cambia los servicios y vuelve a pedir su autorización.</p><p class="ayuda">${quien}${o.autorizacionNota ? '<br>' + escapar(o.autorizacionNota) : ''}</p></div>`;
  };

  /** Quien atiende al cliente o trabaja el taller puede corregir la revisión, el código y las fotos mientras la orden siga abierta. */
  const puedeEditar = o.estado <= 3 && (puedeTrabajar || puedeResponder);

  /** El técnico reportó que la reparación no quedó: por qué y qué sigue. */
  const cuadroNoQuedo = () => !o.noQuedoMotivo ? '' : `<div class="tarjeta" style="border-left:5px solid #dc2626;">
    <h2>${ic('circle-x')} La reparación no quedó: ${escapar(o.noQuedoMotivoDisplay || '')}</h2>
    <p>${o.noQuedoDetalle ? escapar(o.noQuedoDetalle) + '<br>' : ''}<span class="ayuda">Lo reportó ${escapar(o.noQuedoPor || '')} · ${formatoFecha(o.noQuedoFecha)}</span></p>
    ${o.estado === 3 ? `<p class="ayuda">${o.regresoPendiente ? 'El equipo debe regresar a ' + escapar(o.nombreTienda || 'la sucursal') + '; al llegar, toca «Regresó a la tienda». ' : ''}Avísale al cliente con «Avisar por WhatsApp» → «No se pudo reparar». Para devolverle el equipo sin cobrar usa «Solo entregar» en JSystem (no genera una venta en $0); si se acuerda cobrar algo (por ejemplo la revisión), déjalo como renglón y usa «Entregar y cobrar».</p>` : ''}</div>`;

  /** La reparación detenida porque falta una pieza. */
  const cuadroEspera = () => !o.esperaMotivo ? '' : `<div class="tarjeta" style="border-left:5px solid #c2410c;">
    <h2>${ic('hourglass')} Esperando una refacción</h2>
    <p><strong>${escapar(o.esperaMotivo)}</strong><br><span class="ayuda">Desde ${formatoFecha(o.esperaDesde)} — el cliente ve en su seguimiento que se espera una pieza.</span></p>
    ${puedeTrabajar ? `<div class="grupo-botones"><button id="es-llego" class="btn btn-verde">${ic('package-check')} Llegó la refacción</button></div>` : ''}</div>`;

  /** Revisión del equipo al recibirlo y su código de desbloqueo. */
  const tarjetaRevision = () => {
    const etiquetas = etiquetasRevision(o.checklist);
    return `<div class="tarjeta"><h2>Revisión al recibir</h2>
      <div id="rv-ver">${etiquetas || '<p class="ayuda">No se hizo la revisión rápida al recibir este equipo.</p>'}
        <div class="detalle-fila"><span class="k">Código de desbloqueo</span><span class="v">${o.codigoDesbloqueo
          ? `<span id="rv-codigo" data-codigo="${escapar(o.codigoDesbloqueo)}">******</span> <button class="enlace" id="rv-mostrar" type="button">Mostrar</button>` : '—'}</span></div>
        ${leerPatron(o.codigoDesbloqueo).length ? `<div id="rv-patron" class="oculto" style="margin:6px 0;">${dibujoPatron(leerPatron(o.codigoDesbloqueo))}</div>` : ''}
        ${puedeEditar ? `<div class="grupo-botones" style="margin-top:8px;"><button id="rv-editar" class="btn btn-gris btn-chico">${ic('clipboard-pen')} Editar revisión y código</button></div>` : ''}
      </div>
      ${puedeEditar ? `<div id="rv-form" class="oculto">${selectoresRevision('rv', o.checklist)}
        <label>Código de desbloqueo</label><input id="rv-codigo-nuevo" maxlength="80" autocomplete="off" value="${escapar(o.codigoDesbloqueo || '')}">
        <div class="grupo-botones" style="margin-top:8px;"><button id="rv-guardar" class="btn btn-azul">Guardar</button><button id="rv-cancelar" class="btn btn-gris">Cancelar</button></div></div>` : ''}
    </div>`;
  };

  const tarjetaFotos = () => `<div class="tarjeta"><h2>${ic('camera')} Fotos del equipo <span id="fo-cuenta" class="ayuda"></span></h2>
    <div id="fo-galeria" class="galeria"><span class="ayuda">Cargando...</span></div>
    ${puedeEditar ? `<div class="grupo-botones" style="margin-top:10px;">
      <label class="btn btn-azul btn-chico" style="display:inline-flex;gap:6px;cursor:pointer;">${ic('camera')} Tomar foto
        <input type="file" id="fo-archivo" accept="image/*" capture="environment" hidden></label>
      <label class="btn btn-azul btn-chico" style="display:inline-flex;gap:6px;cursor:pointer;">${ic('images')} Elegir de la galería
        <input type="file" id="fo-galeria-sel" accept="image/*" multiple hidden></label></div>
      <p class="ayuda">Toma fotos de golpes, rayones o pantalla antes de trabajar el equipo, o elige las que ya tienes en la galería (hasta 8 en total). Se borran solas 90 días después de entregarlo.</p>` : ''}</div>`;

  root.innerHTML = `
    <button class="enlace" onclick="history.length > 1 ? history.back() : navegar('#/taller')" style="margin-bottom:6px;">${ic('arrow-left')} Volver</button>
    ${cabeceraPantalla(escapar(o.folio) + (o.folioLocal ? ` <span class="ayuda">(${escapar(o.folioLocal)})</span>` : ''), `${escapar(o.marca)} ${escapar(o.modelo)} · ingresó ${formatoFecha(o.fechaIngreso)}`, pastillaOrden(o))}
    <div class="kp-h">
      ${kpiH('c1', 'banknote', formatoDinero(o.total), 'Total')}
      ${kpiH('c3', 'circle-check', formatoDinero(o.totalAnticipos), 'Anticipos')}
      ${kpiH('c4', 'clock', formatoDinero(o.saldo), 'Saldo por cobrar')}
    </div>
    ${cuadroAutorizacion()}
    ${cuadroNoQuedo()}
    ${cuadroEspera()}
    ${o.estado === 3 && o.diasListaSinRecoger >= 7 ? `<div class="tarjeta" style="border-left:5px solid ${o.diasListaSinRecoger >= 30 ? '#dc2626' : '#d97706'};">
      <h2>${ic('package-check')} Lleva ${o.diasListaSinRecoger} días lista sin que la recojan</h2>
      <p class="ayuda">${o.ultimoRecordatorio ? 'Último recordatorio: ' + formatoFecha(o.ultimoRecordatorio) + ' —' : 'Aún no se le ha mandado un recordatorio —'}${o.diasListaSinRecoger >= 30 ? ' ya pasó el plazo de 30 días del comprobante;' : ''}
      elige «Recordatorio de recoger» abajo para avisarle.</p></div>` : ''}
    ${tarjetaGarantiaOrden(o)}
    <div class="tarjeta">
      <h2>Avisar al cliente</h2>
      <div class="grupo-botones" style="flex-wrap:wrap;align-items:center;">
        <select id="av-tipo" style="max-width:260px;">
          <option value="">Lo que corresponde ahora</option>
          <option value="RECIBIDA">Equipo recibido (con folio)</option>
          <option value="COTIZACION">Cotización para autorizar</option>
          <option value="PRECIO_CAMBIO">Cambio de precio</option>
          <option value="LISTA">Equipo listo</option>
          <option value="ESPERA_REFACCION">Esperando una refacción</option>
          <option value="SIN_REPARACION">No se pudo reparar</option>
          <option value="RECORDATORIO">Recordatorio de recoger</option>
          <option value="ENTREGADA">Gracias y garantía</option>
        </select>
        <button id="av-enviar" class="btn btn-verde">${ic('message-circle')} Avisar por WhatsApp</button>
        <button id="av-imprimir" class="btn btn-gris">${ic('printer')} Imprimir comprobante</button>
      </div>
      <p class="ayuda">Se abre WhatsApp con el mensaje ya escrito: solo pulsa enviar. Queda anotado en la bitácora.</p>
    </div>
    ${lineas.length || puedeLineas ? `<div class="tarjeta"><h2>Servicios y refacciones</h2>
      ${lineas.length ? lineas.map(l => `<div class="detalle-fila"><span class="k">${escapar(l.nombre)} ×${l.cantidad}${l.nombreTiendaStock && l.tipoProducto !== 'SERVICIO' ? ' <span class="ayuda">· sale de ' + escapar(l.nombreTiendaStock) + '</span>' : ''}</span><span class="v">${l.esRegalo ? 'Regalo' : formatoDinero(l.subtotal)}${puedeLineas ? ` <button type="button" class="btn btn-gris btn-chico ln-quitar" data-d="${l.iddetalle}" title="Quitar este renglón" aria-label="Quitar ${escapar(l.nombre)}">${ic('x')}</button>` : ''}</span></div>`).join('')
        : '<div class="vacio">Aún no hay servicios ni refacciones: agrega la mano de obra y las piezas para cotizar.</div>'}
      ${lineas.length ? `<div class="detalle-fila"><span class="k"><strong>Total</strong></span><span class="v"><strong>${formatoDinero(o.total)}</strong></span></div>` : ''}
      ${puedeLineas ? `<div class="grupo-botones" style="margin-top:10px;"><button type="button" id="ln-abrir" class="btn btn-azul">${ic('plus')} Agregar servicio o refacción</button></div>
        <div id="ln-form" class="oculto" style="margin-top:10px;">
          <label class="ln-modo"><input type="checkbox" id="ln-comprada"> La pieza no está en el inventario: la compré para esta orden</label>
          <div id="ln-inventario">
            <label class="obligatorio">Servicio o refacción</label>
            <select id="ln-producto"><option value="">Cargando...</option></select>
            <div class="dos-cols" style="margin-top:6px;">
              <div><label>Cantidad</label><input id="ln-cantidad" type="number" min="1" step="1" value="1" inputmode="numeric"></div>
              <div><label>Precio de venta</label><input id="ln-precio" type="number" min="0" step="0.01" inputmode="decimal" data-moneda></div>
            </div>
            ${puedeRegalo ? '<label class="ln-modo"><input type="checkbox" id="ln-regalo"> Es un regalo ($0)</label>' : ''}
            <p class="ayuda" id="ln-origen"></p>
          </div>
          <div id="ln-pieza" class="oculto">
            <label class="obligatorio">Descripción de la pieza</label><input id="ln-desc" maxlength="80" placeholder="Ej. Pantalla Samsung A16">
            <div class="dos-cols" style="margin-top:6px;">
              <div><label class="obligatorio">Costo de cada pieza</label><input id="ln-costo" type="number" min="0" step="0.01" inputmode="decimal" data-moneda></div>
              <div><label class="obligatorio">Precio al cliente</label><input id="ln-precio-cliente" type="number" min="0.01" step="0.01" inputmode="decimal" data-moneda></div>
            </div>
            <div style="margin-top:6px;"><label>Cantidad</label><input id="ln-cantidad-pieza" type="number" min="1" step="1" value="1" inputmode="numeric"></div>
            <p class="ayuda">La pieza entra al inventario del taller con su costo y sale al entregar la orden. El gasto en efectivo, si lo hubo, se registra aparte en Caja.</p>
          </div>
          <div class="grupo-botones" style="margin-top:8px;"><button type="button" id="ln-guardar" class="btn btn-verde">Agregar</button><button type="button" id="ln-cancelar" class="btn btn-gris">Cancelar</button></div>
        </div>` : ''}
      </div>` : ''}
    <div class="tarjeta">
      <h2>Información de la orden</h2>
      <div class="detalle-fila"><span class="k">Cliente</span><span class="v">${escapar(o.nombreCliente)}</span></div>
      <div class="detalle-fila"><span class="k">Teléfono</span><span class="v">${escapar(o.telefonoCliente || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Sucursal</span><span class="v">${escapar(o.nombreTienda)}</span></div>
      <div class="detalle-fila"><span class="k">Equipo</span><span class="v">${escapar(o.marca)} ${escapar(o.modelo)}</span></div>
      <div class="detalle-fila"><span class="k">IMEI/Serie</span><span class="v">${escapar(o.imei || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Accesorios</span><span class="v">${escapar(o.accesoriosDejados || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Estado físico</span><span class="v">${escapar(o.estadoFisico || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Falla reportada</span><span class="v">${escapar(o.fallaReportada)}</span></div>
      <div class="detalle-fila"><span class="k">Diagnóstico</span><span class="v">${escapar(o.diagnostico || '—')}</span></div>
      ${puedeEditar && puedeTrabajar ? `<div class="grupo-botones" style="margin:4px 0 8px;"><button type="button" id="dg-editar" class="btn btn-gris btn-chico">${ic('clipboard-pen')} ${o.diagnostico ? 'Editar' : 'Escribir'} diagnóstico</button></div>
        <div id="dg-form" class="oculto"><textarea id="dg-texto" maxlength="1000" placeholder="Lo que encontró el técnico">${escapar(o.diagnostico || '')}</textarea>
        <div class="ayuda">El cliente lo ve al consultar su orden.</div>
        <div class="grupo-botones" style="margin-top:6px;"><button type="button" id="dg-guardar" class="btn btn-azul">Guardar diagnóstico</button><button type="button" id="dg-cancelar" class="btn btn-gris">Cancelar</button></div></div>` : ''}
      <div class="detalle-fila"><span class="k">Técnico</span><span class="v">${escapar(o.nombreTecnico || 'Sin asignar')}${o.nombreTaller ? ' · ' + escapar(o.nombreTaller) : ''}</span></div>
      <div class="detalle-fila"><span class="k">Recibió</span><span class="v">${escapar(o.nombreRecibe)}</span></div>
      <div class="detalle-fila"><span class="k">Fecha prometida</span><span class="v">${o.fechaPromesaHora ? formatoFecha(o.fechaPromesaHora) + (o.horasEstimadas != null ? ' (' + o.horasEstimadas + ' h)' : '') : (o.fechaPromesa || '—')}</span></div>
      ${o.esperaMinutos > 0 ? `<div class="detalle-fila"><span class="k">Esperó refacciones</span><span class="v">${o.esperaMinutos >= 120 ? Math.round(o.esperaMinutos / 60) + ' h' : o.esperaMinutos + ' min'}</span></div>` : ''}
    </div>
    ${tarjetaRevision()}
    ${tarjetaFotos()}

    <div id="dt-acciones" class="tarjeta oculto">
      <h2>Acciones</h2>
      <div class="grupo-botones" id="dt-botones"></div>
      <div id="dt-espera-cont" class="oculto" style="margin-top:10px;">
        <label>¿Qué refacción se espera?</label>
        <input id="dt-espera-texto" maxlength="200" placeholder="Pantalla original del proveedor, llega el jueves">
        <button id="dt-espera-enviar" class="btn btn-azul">Dejar en espera</button>
      </div>
      <div id="dt-noquedo-cont" class="oculto" style="margin-top:10px;">
        <label class="obligatorio">¿Por qué no quedó la reparación?</label>
        <select id="dt-noquedo-motivo">
          <option value="">Elige el motivo</option>
          <option value="SIN_REFACCION">No se consiguió la refacción</option>
          <option value="PLACA_DANADA">Daño en la tarjeta madre (placa)</option>
          <option value="HUMEDAD">Daño por humedad</option>
          <option value="PANTALLA_DANADA">Daño mayor en pantalla o carcasa</option>
          <option value="SOFTWARE">Falla de software que no se pudo resolver</option>
          <option value="NO_CONVIENE">No conviene repararlo (cuesta más que el equipo)</option>
          <option value="CLIENTE_DESISTE">El cliente decidió no repararlo</option>
          <option value="OTRO">Otro motivo</option>
        </select>
        <label>Cuenta qué pasó (obligatorio si el motivo es «otro»)</label>
        <textarea id="dt-noquedo-detalle" maxlength="255"></textarea>
        <button id="dt-noquedo-enviar" class="btn btn-rojo">Reportar que no quedó</button>
      </div>
      <div id="dt-asignar-cont" class="oculto" style="margin-top:10px;">
        <label>Técnico que la repara</label>
        <select id="dt-asignar-tecnico"><option value="">Cargando...</option></select>
        <button id="dt-asignar-enviar" class="btn btn-azul">Asignar técnico</button>
      </div>
      <div id="dt-reabrir-cont" class="oculto" style="margin-top:10px;">
        <label class="obligatorio">¿Por qué se vuelve a reparar?</label>
        <input id="dt-reabrir-texto" maxlength="200" placeholder="El cliente regresó: sigue la falla">
        <button id="dt-reabrir-enviar" class="btn btn-azul">Reabrir la reparación</button>
      </div>
      <div id="dt-nota-cont" class="oculto" style="margin-top:10px;">
        <label>Observación</label>
        <textarea id="dt-nota-texto"></textarea>
        <button id="dt-nota-enviar" class="btn btn-azul">Guardar observación</button>
      </div>
    </div>

    <div class="tarjeta">
      <h2>Bitácora</h2>
      ${(o.historial || []).slice().reverse().map(h => `
        <div class="historial-item">
          <div class="historial-comentario">${escapar(h.comentario)}</div>
          <div class="historial-meta">${escapar(h.nombreUsuario)} · ${formatoFecha(h.fecha)}</div>
        </div>`).join('') || '<div class="vacio">Sin movimientos.</div>'}
    </div>`;

  const fallo = (err) => mostrarMensaje(root, err.network ? 'Sin conexión: esta acción necesita conexión con el servidor.' : err.message, 'error');
  montarGarantiaOrden(o, () => pantallaOrdenDetalle(id), fallo);

  document.getElementById('av-enviar').onclick = async () => {
    const tipo = document.getElementById('av-tipo').value;
    const ventana = window.open('', '_blank');   // se abre ya, por el clic, para que el navegador no lo bloquee
    try {
      const r = await api('POST', `/api/ordenes-servicio/${id}/aviso-whatsapp${tipo ? '?tipo=' + tipo : ''}`);
      if (ventana) ventana.location.href = r.url; else window.location.href = r.url;
      mostrarMensaje(root, `Mensaje «${r.tipoDisplay}» listo en WhatsApp. Pulsa enviar allá.`, 'ok');
    } catch (err) { if (ventana) ventana.close(); fallo(err); }
  };
  document.getElementById('av-imprimir').onclick = () => imprimirComprobanteOrden(o);

  const pedir = document.getElementById('au-pedir');
  if (pedir) pedir.onclick = async () => {
    try { await api('POST', `/api/ordenes-servicio/${id}/autorizacion/solicitar`); pantallaOrdenDetalle(id); } catch (err) { fallo(err); }
  };
  let autoriza = true;
  const abrirForm = (si) => { autoriza = si; document.getElementById('au-form').classList.remove('oculto'); document.getElementById('au-guardar').textContent = si ? 'Guardar: el cliente autorizó' : 'Guardar: el cliente no autorizó'; };
  if (document.getElementById('au-si')) {
    document.getElementById('au-si').onclick = () => abrirForm(true);
    document.getElementById('au-no').onclick = () => abrirForm(false);
    document.getElementById('au-guardar').onclick = async () => {
      try {
        await api('POST', `/api/ordenes-servicio/${id}/autorizacion`, { autorizada: autoriza, medio: document.getElementById('au-medio').value, nota: document.getElementById('au-nota').value.trim() || null });
        pantallaOrdenDetalle(id);
      } catch (err) { fallo(err); }
    };
  }

  // Revisión al recibir y código de desbloqueo
  const rvMostrar = document.getElementById('rv-mostrar');
  if (rvMostrar) rvMostrar.onclick = () => {
    const el = document.getElementById('rv-codigo');
    const oculto = el.textContent === '******';
    el.textContent = oculto ? el.dataset.codigo : '******';
    rvMostrar.textContent = oculto ? 'Ocultar' : 'Mostrar';
    const dib = document.getElementById('rv-patron');
    if (dib) dib.classList.toggle('oculto', !oculto);   // un patrón se ve dibujado, no solo como números
  };
  if (document.getElementById('rv-editar')) {
    montarPatron(document.getElementById('rv-codigo-nuevo'));
    const alternar = (editando) => {
      document.getElementById('rv-ver').classList.toggle('oculto', editando);
      document.getElementById('rv-form').classList.toggle('oculto', !editando);
    };
    document.getElementById('rv-editar').onclick = () => alternar(true);
    document.getElementById('rv-cancelar').onclick = () => alternar(false);
    document.getElementById('rv-guardar').onclick = async () => {
      try {
        await api('PATCH', `/api/ordenes-servicio/${id}`, { checklist: leerRevision('rv'), codigoDesbloqueo: document.getElementById('rv-codigo-nuevo').value.trim() });
        pantallaOrdenDetalle(id);
      } catch (err) { fallo(err); }
    };
  }

  // Fotos del equipo
  const galeria = document.getElementById('fo-galeria');
  const verFoto = (src, f) => {
    const visor = document.createElement('div');
    visor.className = 'visor-foto';
    visor.innerHTML = `<img src="${src}" alt="Foto del equipo"><div class="visor-barra"><span>${escapar(f.descripcion || '')}</span>
      ${puedeEditar ? '<button class="btn btn-rojo btn-chico" id="vf-borrar">Borrar</button>' : ''}<button class="btn btn-gris btn-chico" id="vf-cerrar">Cerrar</button></div>`;
    document.body.appendChild(visor);
    visor.onclick = (e) => { if (e.target === visor) visor.remove(); };
    visor.querySelector('#vf-cerrar').onclick = () => visor.remove();
    const borrar = visor.querySelector('#vf-borrar');
    if (borrar) borrar.onclick = async () => {
      if (!confirm('¿Borrar esta foto?')) return;
      try { await api('DELETE', `/api/ordenes-servicio/${id}/fotos/${f.idfoto}`); visor.remove(); pintarFotos(); } catch (err) { fallo(err); }
    };
  };
  const pintarFotos = async () => {
    try {
      const lista = await api('GET', `/api/ordenes-servicio/${id}/fotos`);
      document.getElementById('fo-cuenta').textContent = lista.length ? `(${lista.length})` : '';
      if (!lista.length) { galeria.innerHTML = '<span class="ayuda">Sin fotos.</span>'; return; }
      galeria.innerHTML = lista.map(f => `<img class="foto" data-f="${f.idfoto}" alt="${escapar(f.descripcion || 'Foto del equipo')}" title="${escapar(f.descripcion || '')}">`).join('');
      galeria.querySelectorAll('img').forEach(img => {
        const f = lista.find(x => String(x.idfoto) === img.dataset.f);
        apiImagenUrl(`/api/ordenes-servicio/${id}/fotos/${img.dataset.f}`).then(u => { img.src = u; }).catch(() => { img.alt = 'No se pudo cargar'; });
        img.onclick = () => { if (img.src) verFoto(img.src, f); };
      });
    } catch (err) { galeria.innerHTML = `<span class="ayuda">${escapar(err.network ? 'Sin conexión: las fotos solo se ven en línea.' : err.message)}</span>`; }
  };
  // Sube una o varias fotos (cámara o galería): la descripción se pregunta solo cuando es una; se reduce cada una antes de enviarla
  const subirFotos = async (entrada) => {
    const archivos = [...entrada.files];
    if (!archivos.length) return;
    const desc = archivos.length === 1 ? (prompt('¿Qué muestra la foto? (opcional)', '') || '').trim() : '';
    let hechas = 0;
    for (const f of archivos) {
      galeria.insertAdjacentHTML('beforeend', `<span class="ayuda">Subiendo ${hechas + 1} de ${archivos.length}...</span>`);
      try {
        const blob = await reducirFoto(f);
        await apiSubirImagen(`/api/ordenes-servicio/${id}/fotos${desc ? '?descripcion=' + encodeURIComponent(desc) : ''}`, blob);
        hechas++;
      } catch (err) { fallo(err); break; }   // el límite de 8 u otro error detiene el resto, con su aviso
    }
    entrada.value = '';
    pintarFotos();
  };
  ['fo-archivo', 'fo-galeria-sel'].forEach(idEntrada => {
    const entrada = document.getElementById(idEntrada);
    if (entrada) entrada.onchange = () => subirFotos(entrada);
  });
  pintarFotos();

  // Diagnóstico: lo que encontró el técnico
  if (document.getElementById('dg-editar')) {
    document.getElementById('dg-editar').onclick = () => document.getElementById('dg-form').classList.toggle('oculto');
    document.getElementById('dg-cancelar').onclick = () => document.getElementById('dg-form').classList.add('oculto');
    document.getElementById('dg-guardar').onclick = async (ev) => {
      ev.currentTarget.disabled = true;
      try { await api('PATCH', `/api/ordenes-servicio/${id}`, { diagnostico: document.getElementById('dg-texto').value.trim() }); pantallaOrdenDetalle(id); }
      catch (err) { ev.currentTarget.disabled = false; fallo(err); }
    };
  }

  // Servicios y refacciones de la orden: quitar un renglón y agregar uno (del inventario del taller o una pieza comprada para esta orden)
  if (puedeLineas) {
    document.querySelectorAll('.ln-quitar').forEach(b => b.onclick = async () => {
      if (!confirm('¿Quitar este renglón de la orden?')) return;
      b.disabled = true;
      try { await api('DELETE', `/api/ordenes-servicio/${id}/lineas/${b.dataset.d}`); pantallaOrdenDetalle(id); }
      catch (err) { b.disabled = false; fallo(err); }
    });
    const form = document.getElementById('ln-form');
    const selProducto = document.getElementById('ln-producto');
    const inpPrecio = document.getElementById('ln-precio');
    const chkComprada = document.getElementById('ln-comprada');
    const chkRegalo = document.getElementById('ln-regalo');
    let catalogo = null;
    const cargarCatalogo = async () => {
      if (catalogo) return;
      try {
        const lista = await api('GET', `/api/productos/tienda/${codtiInventario}`);
        // Los equipos no son refacción; de los servicios solo la mano de obra del taller (el resto se cobra en caja); lo demás, si hay existencias
        catalogo = lista.filter(p => p.tipo !== 'CELULAR' && (p.tipo === 'SERVICIO' ? p.paraReparacion === true : Number(p.stock) > 0))
          .sort((a, b) => String(a.nombreProductoMaster).localeCompare(String(b.nombreProductoMaster), 'es'));
        selProducto.innerHTML = '<option value="">Elige una refacción o la mano de obra</option>' + catalogo.map(p =>
          `<option value="${escapar(p.codpro)}">${escapar(p.codpro)} — ${escapar(p.nombreProductoMaster)}${p.tipo === 'SERVICIO' ? '' : ' (existencias ' + Number(p.stock) + ')'}</option>`).join('');
      } catch (err) { selProducto.innerHTML = '<option value="">No se pudo cargar el catálogo</option>'; fallo(err); }
    };
    document.getElementById('ln-origen').textContent = 'Las refacciones salen del inventario de ' + (o.codtiTaller != null ? (o.nombreTaller || 'el taller') : 'tu sucursal') + '. El cobro se hace en ' + (o.nombreTienda || 'la sucursal de la orden') + '.';
    document.getElementById('ln-abrir').onclick = () => { form.classList.remove('oculto'); cargarCatalogo(); };
    document.getElementById('ln-cancelar').onclick = () => form.classList.add('oculto');
    selProducto.onchange = () => {
      const p = (catalogo || []).find(x => x.codpro === selProducto.value);
      if (p) inpPrecio.value = Number(p.preciopub || 0).toFixed(2);
    };
    if (chkRegalo) chkRegalo.onchange = () => { inpPrecio.disabled = chkRegalo.checked; if (chkRegalo.checked) inpPrecio.value = '0.00'; };
    chkComprada.onchange = () => {
      document.getElementById('ln-inventario').classList.toggle('oculto', chkComprada.checked);
      document.getElementById('ln-pieza').classList.toggle('oculto', !chkComprada.checked);
      document.getElementById('ln-guardar').textContent = chkComprada.checked ? 'Agregar la pieza' : 'Agregar';
    };
    document.getElementById('ln-guardar').onclick = async (ev) => {
      const boton = ev.currentTarget;
      let url, cuerpo;
      if (chkComprada.checked) {
        const descripcion = document.getElementById('ln-desc').value.trim();
        const costo = Number(document.getElementById('ln-costo').value);
        const precio = Number(document.getElementById('ln-precio-cliente').value);
        const cantidad = Math.floor(Number(document.getElementById('ln-cantidad-pieza').value));
        if (!descripcion) { fallo(new Error('Describe la pieza.')); return; }
        if (document.getElementById('ln-costo').value === '' || !(costo >= 0)) { fallo(new Error('Indica cuánto costó la pieza.')); return; }
        if (!(precio > 0)) { fallo(new Error('Indica el precio al cliente (mayor a cero).')); return; }
        if (!(cantidad >= 1)) { fallo(new Error('La cantidad mínima es 1.')); return; }
        url = `/api/ordenes-servicio/${id}/piezas-compradas`;
        cuerpo = { descripcion, cantidad, costo, precio };
      } else {
        const codpro = selProducto.value;
        const cantidad = Math.floor(Number(document.getElementById('ln-cantidad').value));
        if (!codpro) { fallo(new Error('Elige un servicio o una refacción.')); return; }
        if (!(cantidad >= 1)) { fallo(new Error('La cantidad mínima es 1.')); return; }
        url = `/api/ordenes-servicio/${id}/lineas`;
        cuerpo = { codpro, cantidad, esRegalo: !!(chkRegalo && chkRegalo.checked) };
        if (inpPrecio.value !== '' && !(chkRegalo && chkRegalo.checked)) cuerpo.precioUnitario = Number(inpPrecio.value);
      }
      boton.disabled = true;   // un segundo toque no lo manda dos veces
      try { await api('POST', url, cuerpo); pantallaOrdenDetalle(id); }
      catch (err) { boton.disabled = false; fallo(err); }
    };
  }

  if (!puedeTrabajar && !esTecnicoLibre) return;

  const llego = document.getElementById('es-llego');
  if (llego) llego.onclick = () => accionSimple(id, 'espera/terminar', 'POST');

  const contAcc = document.getElementById('dt-acciones');
  const botones = document.getElementById('dt-botones');
  contAcc.classList.remove('oculto');
  const acciones = [];

  if (esTecnicoLibre) acciones.push({ t: ic('hand') + ' Recibir en el taller', color: 'btn-azul', fn: () => accionSimple(id, 'tomar', 'POST') });
  if (o.estado === 3 && o.regresoPendiente) acciones.push({ t: ic('truck') + ' Regresó a la tienda', color: 'btn-azul', fn: () => accionSimple(id, 'regreso', 'POST') });
  if (puedeTrabajar && o.estado === 1 && o.idTecnico && !o.esperaMotivo) acciones.push({ t: '▶️ Iniciar reparación', color: 'btn-verde', fn: () => accionSimple(id, 'iniciar', 'POST') });
  if (puedeTrabajar && o.estado === 2 && !o.esperaMotivo) {
    // Sin servicios ni refacciones el servidor la rechaza: el botón avisa de entrada en vez de fallar al tocarlo
    const sinRenglones = !(o.lineas || []).length;
    acciones.push({ t: ic('circle-check') + ' Marcar lista', color: 'btn-verde', sinRenglones, fn: () => accionSimple(id, 'lista', 'POST') });
  }
  if (puedeTrabajar && viva && !o.esperaMotivo) acciones.push({ t: ic('hourglass') + ' Esperar refacción', color: 'btn-gris', fn: () => document.getElementById('dt-espera-cont').classList.toggle('oculto') });
  if (puedeTrabajar && viva && o.estado <= 2) acciones.push({ t: ic('circle-x') + ' No quedó', color: 'btn-gris', fn: () => document.getElementById('dt-noquedo-cont').classList.toggle('oculto') });
  if (puedeTrabajar && viva && (SUPERIOR.includes(s.rol) || s.tecnicoEncargado)) acciones.push({ t: ic('user') + (o.idTecnico ? ' Cambiar técnico' : ' Asignar técnico'), color: 'btn-gris', fn: async () => {
    const cont = document.getElementById('dt-asignar-cont');
    cont.classList.toggle('oculto');
    const sel = document.getElementById('dt-asignar-tecnico');
    if (cont.classList.contains('oculto') || sel.dataset.listo) return;
    try {
      const tecnicos = await api('GET', '/api/usuarios/tecnicos' + (o.codtiTaller != null ? '?codti=' + o.codtiTaller : ''));
      sel.innerHTML = '<option value="">Elige un técnico</option>' + tecnicos.map(t => `<option value="${t.idusuario}"${t.idusuario === o.idTecnico ? ' selected' : ''}>${escapar(t.nombreCompleto)}${t.tecnicoEncargado ? ' (encargado)' : ''}</option>`).join('');
      sel.dataset.listo = '1';
    } catch (err) { fallo(err); }
  } });
  if (puedeTrabajar && o.estado === 3) acciones.push({ t: ic('rotate-ccw') + ' Reabrir reparación', color: 'btn-gris', fn: () => document.getElementById('dt-reabrir-cont').classList.toggle('oculto') });
  if (puedeTrabajar) acciones.push({ t: ic('clipboard-pen') + ' Agregar observación', color: 'btn-gris', fn: () => document.getElementById('dt-nota-cont').classList.toggle('oculto') });

  if (acciones.length === 0) { contAcc.classList.add('oculto'); return; }
  botones.innerHTML = acciones.map((a, i) => `<button class="btn ${a.color}" data-i="${i}"${a.sinRenglones ? ' disabled title="Agrega al menos un servicio o refacción antes de marcarla como lista"' : ''}>${a.t}</button>`).join('');
  botones.querySelectorAll('button').forEach((b, i) => b.onclick = acciones[i].fn);

  document.getElementById('dt-noquedo-enviar').onclick = async () => {
    const motivo = document.getElementById('dt-noquedo-motivo').value;
    const detalle = document.getElementById('dt-noquedo-detalle').value.trim();
    if (!motivo) { mostrarMensaje(root, 'Elige por qué no quedó.', 'error'); return; }
    if (motivo === 'OTRO' && detalle.length < 5) { mostrarMensaje(root, 'Si el motivo es «otro», cuenta qué pasó.', 'error'); return; }
    if (!confirm('La orden pasa a «Sin reparación» y el equipo regresa a la sucursal. ¿Reportarlo?')) return;
    try {
      await api('POST', `/api/ordenes-servicio/${id}/no-quedo`, { motivo, detalle: detalle || null });
      pantallaOrdenDetalle(id);
    } catch (err) { fallo(err); }
  };

  document.getElementById('dt-espera-enviar').onclick = async () => {
    const texto = document.getElementById('dt-espera-texto').value.trim();
    if (!texto) { mostrarMensaje(root, 'Escribe qué refacción se espera.', 'error'); return; }
    try {
      await api('POST', `/api/ordenes-servicio/${id}/espera`, { comentario: texto });
      pantallaOrdenDetalle(id);
    } catch (err) { fallo(err); }
  };

  document.getElementById('dt-asignar-enviar').onclick = async () => {
    const idTecnico = Number(document.getElementById('dt-asignar-tecnico').value);
    if (!idTecnico) { mostrarMensaje(root, 'Elige el técnico.', 'error'); return; }
    try { await api('POST', `/api/ordenes-servicio/${id}/tecnico`, { idTecnico }); pantallaOrdenDetalle(id); } catch (err) { fallo(err); }
  };

  document.getElementById('dt-reabrir-enviar').onclick = async () => {
    const comentario = document.getElementById('dt-reabrir-texto').value.trim();
    if (!comentario) { mostrarMensaje(root, 'Escribe por qué se reabre.', 'error'); return; }
    if (!confirm('La orden regresa a «En reparación». ¿Reabrirla?')) return;
    try { await api('POST', `/api/ordenes-servicio/${id}/reabrir`, { comentario }); pantallaOrdenDetalle(id); } catch (err) { fallo(err); }
  };

  document.getElementById('dt-nota-enviar').onclick = async () => {
    const texto = document.getElementById('dt-nota-texto').value.trim();
    if (!texto) return;
    try {
      await api('POST', `/api/ordenes-servicio/${id}/notas`, { comentario: texto });
      pantallaOrdenDetalle(id);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión: esta acción necesita conexión con el servidor.' : err.message, 'error');
    }
  };

  async function accionSimple(idOrden, endpoint, metodo) {
    try {
      await api(metodo, `/api/ordenes-servicio/${idOrden}/${endpoint}`);
      pantallaOrdenDetalle(idOrden);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión: esta acción necesita conexión con el servidor.' : err.message, 'error');
    }
  }
}

/** Condiciones que van al pie del comprobante de recepción (el negocio debe revisarlas y ajustarlas a su gusto). */
const CONDICIONES_ORDEN = [
  'El diagnóstico es una estimación y puede cambiar. Si cambia el precio, te avisaremos y esperaremos tu autorización antes de continuar.',
  'Para entregarte el equipo se necesita este comprobante o una identificación.',
  'Pasados 30 días desde que te avisemos que tu equipo está listo, la tienda no se hace responsable de él.',
  'La garantía cubre el trabajo realizado y las piezas cambiadas; no cubre golpes, humedad ni mal uso posteriores.',
  'Respalda tu información: no nos hacemos responsables por los datos del equipo.',
];

/** Por seguridad del personal, lo que se imprime lleva solo el nombre de pila (sin apellidos). */
function primerNombre(nombre) { return String(nombre || '').trim().split(/\s+/)[0] || ''; }

/** Comprobante de recepción para imprimir (papel de ticket de 80 mm o una hoja): folio, equipo, falla, anticipo, fecha prometida, QR de seguimiento y condiciones. */
async function imprimirComprobanteOrden(o, deGarantia) {
  let negocio = 'Skycel';
  try { const n = await api('GET', '/api/configuracion/negocio'); if (n && n.nombreComercial) negocio = n.nombreComercial; } catch { /* se queda el nombre por omisión */ }
  const promesa = o.fechaPromesaHora ? formatoFecha(o.fechaPromesaHora) : (o.fechaPromesa ? formatoFecha(o.fechaPromesa) : '');
  const enlace = `${location.origin}/seguimiento/?f=${encodeURIComponent(o.folio)}`;
  const qr = !/^OS-/.test(o.folio) ? '' : `<img class="qr" src="/api/publico/qr?t=${encodeURIComponent(enlace)}&px=5" alt="QR de seguimiento">`;
  const fila = (k, v) => v ? `<div class="f"><span>${k}</span><b>${escapar(v)}</b></div>` : '';
  const trabajos = (o.lineas || []).map(l => l.nombre).join(', ');
  const cuerpoRecepcion = () => `
    ${fila('Fecha', formatoFecha(o.fechaIngreso))}
    ${fila('Cliente', o.nombreCliente)}${fila('Teléfono', o.telefonoCliente)}
    ${fila('Equipo', `${o.marca} ${o.modelo}`)}${fila('IMEI / serie', o.imei)}
    ${fila('Accesorios', o.accesoriosDejados)}${fila('Estado físico', o.estadoFisico)}
    ${textoRevision(o.checklist) ? `<div class="caja" style="font-size:10.5px;"><b>Revisión al recibir:</b> ${escapar(textoRevision(o.checklist))}</div>` : ''}
    <div class="caja"><b>Falla reportada:</b> ${escapar(o.fallaReportada)}</div>
    ${o.autorizacionEstado === 2 || (o.lineas || []).length ? fila('Costo estimado', formatoDinero(o.total)) : ''}
    ${Number(o.totalAnticipos) > 0 ? fila('Anticipo', formatoDinero(o.totalAnticipos)) : ''}
    ${fila('Fecha prometida', promesa)}`;
  const cuerpoGarantia = () => `
    ${fila('Cliente', o.nombreCliente)}${fila('Teléfono', o.telefonoCliente)}
    ${fila('Equipo', `${o.marca} ${o.modelo}`)}${fila('IMEI / serie', o.imei)}
    ${trabajos ? `<div class="caja"><b>Trabajo realizado:</b> ${escapar(trabajos)}</div>` : ''}
    ${fila('Entregado', diaLargo(diaLocal(o.fechaEntrega)))}
    ${fila('Garantía', textoPlazo(o.diasGarantia))}
    <div class="caja c" style="font-size:14px;">Válida hasta el<br><b>${diaLargo(diaLocal(o.fechaGarantiaHasta))}</b></div>
    ${o.garantiaNota ? `<div class="caja">${escapar(o.garantiaNota)}</div>` : ''}`;
  const condiciones = deGarantia ? [CONDICIONES_ORDEN[3], 'Para hacerla válida presenta este comprobante en la sucursal donde dejaste tu equipo.'] : CONDICIONES_ORDEN;
  const html = `<!doctype html><html lang="es"><head><meta charset="utf-8"><title>${deGarantia ? 'Garantía' : 'Comprobante'} ${escapar(o.folio)}</title>
    <style>
      body { font: 12px/1.35 "Segoe UI", Arial, sans-serif; color:#000; margin: 0 auto; }
      .barra { display:flex; gap:6px; justify-content:center; align-items:center; padding:6px; background:#eef2f7; font:13px Arial,sans-serif; }
      .barra button { padding:6px 10px; border:1px solid #475569; border-radius:6px; background:#fff; cursor:pointer; } .barra button.sel { background:#1e3a8a; color:#fff; }
      @media print { .barra { display:none; } }
      h1 { font-size:15px; text-align:center; margin:4px 0 0; } .c { text-align:center; } .folio { font-size:22px; font-weight:800; text-align:center; margin:4px 0; letter-spacing:1px; }
      .f { display:flex; justify-content:space-between; gap:8px; padding:2px 0; border-bottom:1px dotted #999; } .f span { color:#444; } .f b { text-align:right; }
      .caja { border:1px solid #000; padding:5px; margin:6px 0; } .qr { display:block; margin:6px auto 2px; width:34mm; height:34mm; image-rendering: pixelated; }
      ol { margin:4px 0 0; padding-left:15px; font-size:10px; } .firma { margin-top:22px; border-top:1px solid #000; text-align:center; font-size:10px; padding-top:2px; }
    </style><style id="papel"></style></head><body>
    <div class="barra">Papel: <button data-mm="58">58 mm</button><button data-mm="80">80 mm</button><button id="reimprimir">Imprimir otra vez</button></div>
    <h1>${escapar(negocio)}</h1><div class="c">${escapar(o.nombreTienda || '')}</div>
    <div class="c"><b>${deGarantia ? 'COMPROBANTE DE GARANTÍA' : 'COMPROBANTE DE RECEPCIÓN'}</b></div>
    <div class="folio">${escapar(o.folio)}</div>
    ${o.folioLocal && !deGarantia ? `<div class="c">Folio provisional: ${escapar(o.folioLocal)}</div>` : ''}
    ${deGarantia ? cuerpoGarantia() : cuerpoRecepcion()}
    ${qr}<div class="c" style="font-size:10px;">Sigue tu reparación escaneando el código<br>o en ${escapar(location.host)}/seguimiento<br>(folio y últimos 4 dígitos de tu teléfono)</div>
    <ol>${condiciones.map(c => `<li>${escapar(c)}</li>`).join('')}</ol>
    <div class="firma">Firma del cliente</div>
    <script>
      // El ancho del papel (58 u 80 mm) se recuerda en este equipo; con 58 mm el ticket se estrecha para que no se corte del lado derecho
      let mm = 80; try { mm = Number(localStorage.getItem('skycel-papel-mm')) === 58 ? 58 : 80; } catch (e) { /* sin almacenamiento: 80 mm */ }
      function aplicar(nuevo) {
        mm = nuevo === 58 ? 58 : 80; try { localStorage.setItem('skycel-papel-mm', String(mm)); } catch (e) { /* no se recuerda */ }
        const e = mm === 58;
        document.getElementById('papel').textContent =
          '@page { size: ' + mm + 'mm auto; margin: ' + (e ? 2 : 3) + 'mm; } body { width: ' + (e ? 50 : 74) + 'mm; font-size: ' + (e ? 11 : 12) + 'px; } .folio { font-size: ' + (e ? 18 : 22) + 'px; } .qr { width: ' + (e ? 30 : 34) + 'mm; height: ' + (e ? 30 : 34) + 'mm; } ol { font-size: ' + (e ? 9 : 10) + 'px; } .f { gap: 4px; }';
        document.querySelectorAll('.barra button[data-mm]').forEach(b => b.classList.toggle('sel', Number(b.dataset.mm) === mm));
      }
      // Imprime hasta que el QR terminó de cargar: si se imprime antes, sale sin él y el ticket queda cortado
      function cuandoCarguen() { return Promise.all([...document.images].map(i => i.complete ? null : new Promise(r => { i.onload = i.onerror = r; }))); }
      aplicar(mm);
      document.querySelectorAll('.barra button[data-mm]').forEach(b => b.onclick = () => { aplicar(Number(b.dataset.mm)); setTimeout(() => window.print(), 200); });
      document.getElementById('reimprimir').onclick = () => window.print();
      window.addEventListener('load', () => cuandoCarguen().then(() => setTimeout(() => window.print(), 350)));
    <\/script>
    </body></html>`;
  const w = window.open('', '_blank');
  if (!w) { mostrarMensaje(root, 'El navegador bloqueó la ventana de impresión: permite las ventanas emergentes para este sitio.', 'error'); return; }
  w.document.open(); w.document.write(html); w.document.close();
}

// ── Guardado en el equipo (colas sin conexión) ────────────────────────────

async function pantallaPendientes() {
  root.innerHTML = `
    ${cabeceraPantalla(ic('cloud-upload') + ' Guardado en este equipo', 'Lo que se capturó sin conexión y espera enviarse al servidor')}
    <div class="grupo-botones" style="margin-bottom:14px;">
      <button id="pe-sincronizar" class="btn btn-verde">${ic('refresh-cw')} Intentar enviar todo ahora</button>
    </div>
    <h2>Equipos recibidos sin conexión</h2>
    <div id="pe-ordenes"><div class="vacio">Cargando...</div></div>
    <h2 style="margin-top:20px;">Abonos sin conexión</h2>
    <div id="pe-abonos"><div class="vacio">Cargando...</div></div>`;

  document.getElementById('pe-sincronizar').onclick = async (e) => {
    e.target.disabled = true;
    e.target.innerHTML = '<span class="spinner"></span> Enviando...';
    await Net.sincronizar();
    pantallaPendientes();
  };

  await dibujarColaOrdenes();
  await dibujarColaAbonos();
}

async function dibujarColaOrdenes() {
  const cont = document.getElementById('pe-ordenes');
  const items = (await DB.todas('recepciones_pendientes')).sort((a, b) => b.creado.localeCompare(a.creado));
  if (items.length === 0) { cont.innerHTML = '<div class="vacio">No hay recepciones guardadas en este equipo.</div>'; return; }

  cont.innerHTML = items.map(it => `
      <div class="orden-item" data-clave="${it.clave}">
        <div class="orden-cab">
          <span class="orden-folio">${escapar(it.payload.folioLocal || it.folio || '—')}</span>
          ${it.estado === 'enviada'
            ? `<span class="pastilla lista">${ic('circle-check')} Enviada${it.folio ? ' (' + escapar(it.folio) + ')' : ''}</span>`
            : it.estado === 'error' ? '<span class="pastilla error">' + ic('triangle-alert') + ' Revisar</span>' : '<span class="pastilla pendiente">' + ic('hourglass') + ' Por enviar</span>'}
        </div>
        <div class="orden-equipo">${escapar(it.resumen)}</div>
        <div class="orden-cliente">${escapar(it.clienteResumen || '')}</div>
        <div class="orden-fecha" style="margin-top:6px;">${formatoFecha(it.creado)}</div>
        ${it.estado === 'error' ? `<div class="mensaje error" style="margin-top:8px;">${escapar(it.error)}</div>
          <div class="grupo-botones"><button class="btn btn-azul btn-chico oe-reintentar" data-clave="${it.clave}">Reintentar</button>
          <button class="btn btn-rojo btn-chico oe-descartar" data-clave="${it.clave}">Descartar</button></div>` : ''}
        ${it.estado === 'enviada' && it.idorden ? `<div style="margin-top:8px;"><button class="enlace oe-ver" data-id="${it.idorden}">Ver la orden →</button></div>` : ''}
      </div>`).join('');

  cont.querySelectorAll('.oe-reintentar').forEach(b => b.onclick = async () => {
    const it = (await DB.todas('recepciones_pendientes')).find(x => x.clave === b.dataset.clave);
    if (it) { it.estado = 'pendiente'; it.error = null; await DB.put('recepciones_pendientes', it); await Net.sincronizar(); pantallaPendientes(); }
  });
  cont.querySelectorAll('.oe-descartar').forEach(b => b.onclick = async () => {
    if (!confirm('¿Descartar esta recepción? No se enviará al servidor.')) return;
    await DB.eliminar('recepciones_pendientes', b.dataset.clave);
    pantallaPendientes();
  });
  cont.querySelectorAll('.oe-ver').forEach(b => b.onclick = () => navegar('#/orden/' + b.dataset.id));
}

async function dibujarColaAbonos() {
  const cont = document.getElementById('pe-abonos');
  const items = (await DB.todas('abonos_pendientes')).sort((a, b) => b.creado.localeCompare(a.creado));
  if (items.length === 0) { cont.innerHTML = '<div class="vacio">No hay abonos guardados en este equipo.</div>'; return; }

  cont.innerHTML = items.map(it => `
      <div class="orden-item" data-clave="${it.clave}">
        <div class="orden-cab">
          <span class="orden-folio">${escapar(it.noFactura)}</span>
          ${it.estado === 'enviada' ? '<span class="pastilla lista">' + ic('circle-check') + ' Enviado</span>'
            : it.estado === 'error' ? '<span class="pastilla error">' + ic('triangle-alert') + ' Revisar</span>' : '<span class="pastilla pendiente">' + ic('hourglass') + ' Por enviar</span>'}
        </div>
        <div class="orden-equipo">${formatoDinero(it.payload.monto)} · ${escapar(it.metodoPago)}</div>
        <div class="orden-cliente">${escapar(it.cliente || '')}</div>
        <div class="orden-fecha" style="margin-top:6px;">${formatoFecha(it.creado)}</div>
        ${it.estado === 'error' ? `<div class="mensaje error" style="margin-top:8px;">${escapar(it.error)}</div>
          <div class="grupo-botones"><button class="btn btn-azul btn-chico ab-reintentar" data-clave="${it.clave}">Reintentar</button>
          <button class="btn btn-rojo btn-chico ab-descartar" data-clave="${it.clave}">Descartar</button></div>` : ''}
      </div>`).join('');

  cont.querySelectorAll('.ab-reintentar').forEach(b => b.onclick = async () => {
    const it = (await DB.todas('abonos_pendientes')).find(x => x.clave === b.dataset.clave);
    if (it) { it.estado = 'pendiente'; it.error = null; await DB.put('abonos_pendientes', it); await Net.sincronizar(); pantallaPendientes(); }
  });
  cont.querySelectorAll('.ab-descartar').forEach(b => b.onclick = async () => {
    if (!confirm('¿Descartar este abono? No se enviará al servidor.')) return;
    await DB.eliminar('abonos_pendientes', b.dataset.clave);
    pantallaPendientes();
  });
}

// ── Clientes ──────────────────────────────────────────────────────────────

async function pantallaClientes() {
  const s = Sesion.obtener();
  const puedeCrear = Sesion.tiene('CLIENTE_EDITAR');
  root.innerHTML = `
    ${cabeceraPantalla(ic('users') + ' Clientes', 'Gestión de clientes y su historial de compras', puedeCrear ? `<button id="cl-nuevo" class="btn btn-azul">${ic('plus')} Nuevo cliente</button>` : '')}
    <div id="cl-form" class="oculto"></div>
    <div class="kp-h">
      ${kpiH('c1', 'users', '…', 'Total de clientes', 'cl-k-total')}
      ${kpiH('c5', 'shield-check', '…', 'Clientes VIP', 'cl-k-vip')}
      ${kpiH('c4', 'users', '…', 'Frecuentes', 'cl-k-frec')}
      ${kpiH('c3', 'banknote', '…', 'Total en ventas', 'cl-k-total-gastado')}
    </div>
    <div class="tarjeta iv-filtros">
      <div class="iv-filtros-fila fila-2">
        <div class="buscador buscar-ic">${ic('search')}<input id="cl-buscar" placeholder="Buscar por nombre o teléfono..."></div>
        <select id="cl-tipo" aria-label="Tipo de cliente"><option value="">Todos los tipos</option></select>
      </div>
      <div id="cl-lista" style="margin-top:14px;"><div class="vacio">Cargando...</div></div>
    </div>`;

  const cont = document.getElementById('cl-lista');
  let clientes = [];
  try {
    clientes = await api('GET', '/api/clientes?soloActivos=true');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor: la lista de clientes necesita el servidor.' : err.message)}</div>`;
    return;
  }

  const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = String(v); };
  poner('cl-k-total', clientes.length);
  poner('cl-k-vip', clientes.filter(c => c.tipoClienteDisplay === 'VIP').length);
  poner('cl-k-frec', clientes.filter(c => c.tipoClienteDisplay === 'Frecuente').length);
  poner('cl-k-total-gastado', formatoDinero(clientes.reduce((sum, c) => sum + Number(c.totalGastado || 0), 0)));
  const selTipo = document.getElementById('cl-tipo');
  [...new Set(clientes.map(c => c.tipoClienteDisplay).filter(Boolean))].forEach(t => selTipo.insertAdjacentHTML('beforeend', `<option value="${escapar(t)}">${escapar(t)}</option>`));

  const dibujar = () => {
    const q = quitarAcentos(document.getElementById('cl-buscar').value.trim()).toLowerCase();
    const tipo = selTipo.value;
    const lista = clientes.filter(c => (!tipo || c.tipoClienteDisplay === tipo) &&
      (!q || quitarAcentos(c.nombreCompleto || '').toLowerCase().includes(q) || (c.telefono || '').includes(q)));
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">No hay clientes que coincidan.</div>'; return; }
    const recorte = lista.slice(0, 100);
    cont.innerHTML = `
      <div class="tabla-cont"><table class="tabla">
        <thead><tr><th>Nombre</th><th>Teléfono</th><th>Correo</th><th>Compras</th><th>Total gastado</th><th>Puntos</th><th>Tipo</th></tr></thead>
        <tbody>${recorte.map(c => `
          <tr data-id="${c.idcliente}">
            <td class="tabla-nombre">${escapar(c.nombreCompleto)}</td><td>${escapar(c.telefono || '—')}</td><td>${escapar(c.correo || '—')}</td>
            <td>${c.totalCompras ?? 0}</td><td class="tabla-precio">${formatoDinero(c.totalGastado)}</td><td>${c.puntos ?? 0}</td>
            <td>${pastillaColor(c.tipoClienteDisplay, c.tipoColor)}</td>
          </tr>`).join('')}</tbody>
      </table></div>
      <div class="inv-tarjetas">${recorte.map(c => `
        <div class="orden-item" data-id="${c.idcliente}">
          <div class="orden-cab"><span class="orden-folio">${escapar(c.nombreCompleto)}</span>${pastillaColor(c.tipoClienteDisplay, c.tipoColor)}</div>
          <div class="orden-cliente">${escapar(c.telefono || 'Sin teléfono')}</div>
        </div>`).join('')}</div>
      ${lista.length > recorte.length ? `<div class="ayuda" style="margin-top:8px;">Mostrando ${recorte.length} de ${lista.length}: escribe arriba para buscar al que necesitas.</div>` : ''}`;
    cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/cliente/' + el.dataset.id));
  };
  dibujar();
  document.getElementById('cl-buscar').addEventListener('input', dibujar);
  selTipo.addEventListener('change', dibujar);

  if (puedeCrear) {
    document.getElementById('cl-nuevo').onclick = () => {
      const cont2 = document.getElementById('cl-form');
      cont2.classList.toggle('oculto');
      if (!cont2.classList.contains('oculto')) dibujarFormularioCliente(cont2, null, () => { navegar('#/clientes'); render(); });
    };
  }
}

/** Formulario para crear o editar un cliente, dentro de {@code cont}. */
function dibujarFormularioCliente(cont, cliente, alGuardar) {
  cont.innerHTML = `
    <div class="tarjeta">
      <h2>${cliente ? 'Editar cliente' : 'Nuevo cliente'}</h2>
      <label class="obligatorio">Nombre completo</label>
      <input id="cf-nombre" value="${escapar(cliente?.nombreCompleto || '')}">
      <label>Teléfono</label>
      <input id="cf-tel" inputmode="tel" value="${escapar(cliente?.telefono || '')}">
      <label>Correo</label>
      <input id="cf-correo" type="email" value="${escapar(cliente?.correo || '')}">
      <label>Dirección</label>
      <input id="cf-dir" value="${escapar(cliente?.direccion || '')}">
      <button id="cf-guardar" class="btn btn-verde">Guardar</button>
    </div>`;
  document.getElementById('cf-guardar').onclick = async (e) => {
    const nombreCompleto = document.getElementById('cf-nombre').value.trim();
    if (!nombreCompleto) { mostrarMensaje(root, 'El nombre es obligatorio.', 'error'); return; }
    const payload = {
      nombreCompleto,
      telefono: document.getElementById('cf-tel').value.trim() || null,
      correo: document.getElementById('cf-correo').value.trim() || null,
      direccion: document.getElementById('cf-dir').value.trim() || null,
    };
    e.target.disabled = true;
    try {
      if (cliente) await api('PUT', '/api/clientes/' + cliente.idcliente, payload);
      else await api('POST', '/api/clientes', payload);
      alGuardar();
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión: esta acción necesita conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

async function pantallaClienteDetalle(id) {
  const s = Sesion.obtener();
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let c;
  try {
    c = await api('GET', '/api/clientes/' + id);
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/clientes')">Ir a clientes</button></div>`;
    return;
  }

  root.innerHTML = `
    <button class="enlace" onclick="navegar('#/clientes')" style="margin-bottom:6px;">${ic('arrow-left')} Volver a clientes</button>
    ${cabeceraPantalla(escapar(c.nombreCompleto), escapar(c.telefono || 'Sin teléfono'), pastillaColor(c.tipoClienteDisplay, c.tipoColor))}
    <div class="kp-h">
      ${kpiH('c1', 'receipt', String(c.totalCompras ?? 0), 'Compras')}
      ${kpiH('c3', 'banknote', formatoDinero(c.totalGastado), 'Total gastado')}
      ${kpiH('c5', 'tags', String(c.puntos ?? 0), 'Puntos')}
    </div>
    <div class="tarjeta">
      <h2>Datos del cliente</h2>
      <div class="detalle-fila"><span class="k">Teléfono</span><span class="v">${escapar(c.telefono || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Correo</span><span class="v">${escapar(c.correo || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Dirección</span><span class="v">${escapar(c.direccion || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Cliente desde</span><span class="v">${formatoFecha(c.fechaRegistro)}</span></div>
    </div>
    <div id="cd-form"></div>
    <div class="grupo-botones" id="cd-acciones"></div>`;

  const acciones = document.getElementById('cd-acciones');
  const botones = [];
  if (Sesion.tiene('CLIENTE_EDITAR')) botones.push({ t: ic('pencil') + ' Editar', color: 'btn-azul', fn: () => dibujarFormularioCliente(document.getElementById('cd-form'), c, () => pantallaClienteDetalle(id)) });
  if (Sesion.tiene('CLIENTE_DESACTIVAR')) botones.push({ t: ic('trash-2') + ' Desactivar', color: 'btn-rojo', fn: async () => {
    if (!confirm('¿Desactivar a ' + c.nombreCompleto + '? Ya no aparecerá en la lista.')) return;
    try { await api('DELETE', '/api/clientes/' + id); navegar('#/clientes'); }
    catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
  } });
  if (botones.length) {
    acciones.innerHTML = botones.map((b, i) => `<button class="btn ${b.color}" data-i="${i}">${b.t}</button>`).join('');
    acciones.querySelectorAll('button').forEach((b, i) => b.onclick = botones[i].fn);
  }
}

// ── Cuentas por cobrar ───────────────────────────────────────────────────

const METODOS_ABONO = { 1: 'Efectivo', 2: 'Tarjeta', 3: 'Transferencia', 4: 'PayJoy' };

async function pantallaCxC() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('CUENTAS_COBRAR')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver cuentas por cobrar.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('credit-card') + ' Cuentas por cobrar', 'Control de créditos y pagos pendientes de los clientes')}
    <div class="kp-h">
      ${kpiH('c4', 'banknote', '…', 'Total pendiente', 'cx-k-pend')}
      ${kpiH('c6', 'triangle-alert', '…', 'Total vencido', 'cx-k-venc')}
      ${kpiH('c1', 'credit-card', '…', 'Cuentas activas', 'cx-k-n')}
    </div>
    <div class="tarjeta iv-filtros">
      <div class="iv-filtros-fila fila-2">
        <div class="buscador buscar-ic">${ic('search')}<input id="cx-buscar" placeholder="Buscar por cliente o factura..."></div>
        <select id="cx-estado" aria-label="Estado"><option value="">Todos los estados</option></select>
      </div>
      <div id="cx-lista" style="margin-top:14px;"><div class="vacio">Cargando...</div></div>
    </div>`;

  const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
  api('GET', '/api/cuentas-por-cobrar/resumen').then(r => {
    poner('cx-k-pend', formatoDinero(r.totalPendiente));
    poner('cx-k-venc', formatoDinero(r.totalVencido));
    poner('cx-k-n', String(r.cuentasActivas));
    const venc = document.getElementById('cx-k-venc'); if (venc && Number(r.totalVencido) > 0) venc.style.color = 'var(--rojo)';
  }).catch(() => { poner('cx-k-pend', '—'); poner('cx-k-venc', '—'); poner('cx-k-n', '—'); });

  const cont = document.getElementById('cx-lista');
  try {
    const cuentas = await api('GET', '/api/cuentas-por-cobrar?soloActivas=true');
    cuentas.sort((a, b) => a.diasVencimiento - b.diasVencimiento);
    const selEstado = document.getElementById('cx-estado');
    [...new Set(cuentas.map(c => c.estadoDisplay))].forEach(e => selEstado.insertAdjacentHTML('beforeend', `<option value="${escapar(e)}">${escapar(e)}</option>`));
    const dibujar = () => {
      const q = quitarAcentos(document.getElementById('cx-buscar').value.trim()).toLowerCase();
      const est = selEstado.value;
      const lista = cuentas.filter(c => (!est || c.estadoDisplay === est) && (!q || quitarAcentos(`${c.noFactura} ${c.nombreCliente}`).toLowerCase().includes(q)));
      if (lista.length === 0) { cont.innerHTML = '<div class="vacio">No hay cuentas que mostrar.</div>'; return; }
      cont.innerHTML = `
        <div class="tabla-cont"><table class="tabla">
          <thead><tr><th>No. factura</th><th>Cliente</th><th>Emisión</th><th>Vencimiento</th><th>Días</th><th>Monto total</th><th>Pagado</th><th>Saldo pendiente</th><th>Estado</th></tr></thead>
          <tbody>${lista.map(c => `
            <tr data-id="${c.idcuenta}">
              <td>${escapar(c.noFactura)}</td><td class="tabla-nombre">${escapar(c.nombreCliente)}</td>
              <td>${escapar(c.fechaEmision)}</td><td>${escapar(c.fechaVencimiento)}</td>
              <td class="${c.diasVencimiento < 0 ? 'dias-neg' : 'dias-pos'}">${c.diasVencimiento > 0 ? '+' : ''}${c.diasVencimiento}</td>
              <td>${formatoDinero(c.montoTotal)}</td><td class="monto-ok">${formatoDinero(c.montoPagado)}</td>
              <td class="tabla-precio monto-rojo">${formatoDinero(c.saldoPendiente)}</td>
              <td>${pastillaColor(c.estadoDisplay, c.estadoColor)}</td>
            </tr>`).join('')}</tbody>
        </table></div>
        <div class="inv-tarjetas">${lista.map(c => `
          <div class="orden-item" data-id="${c.idcuenta}">
            <div class="orden-cab"><span class="orden-folio">${escapar(c.noFactura)}</span>${pastillaColor(c.estadoDisplay, c.estadoColor)}</div>
            <div class="orden-equipo">${escapar(c.nombreCliente)}</div>
            <div class="orden-meta"><span class="orden-fecha">${textoDias(c.diasVencimiento)}</span><span style="font-weight:700;">${formatoDinero(c.saldoPendiente)}</span></div>
          </div>`).join('')}</div>`;
      cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/cuenta/' + el.dataset.id));
    };
    document.getElementById('cx-buscar').addEventListener('input', dibujar);
    selEstado.addEventListener('change', dibujar);
    dibujar();
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function pantallaCuentaDetalle(id) {
  const s = Sesion.obtener();
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let cuenta;
  try {
    const todas = await api('GET', '/api/cuentas-por-cobrar');
    cuenta = todas.find(c => String(c.idcuenta) === String(id));
    if (!cuenta) throw new ApiError('No se encontró la cuenta.', {});
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/cxc')">Ir a cuentas por cobrar</button></div>`;
    return;
  }

  root.innerHTML = `
    <button class="enlace" onclick="navegar('#/cxc')" style="margin-bottom:6px;">${ic('arrow-left')} Volver a cuentas por cobrar</button>
    ${cabeceraPantalla(escapar(cuenta.noFactura), escapar(cuenta.nombreCliente), pastillaColor(cuenta.estadoDisplay, cuenta.estadoColor))}
    <div class="kp-h">
      ${kpiH('c1', 'banknote', formatoDinero(cuenta.montoTotal), 'Monto total')}
      ${kpiH('c3', 'circle-check', formatoDinero(cuenta.montoPagado), 'Pagado')}
      ${kpiH('c4', 'clock', formatoDinero(cuenta.saldoPendiente), 'Saldo pendiente')}
    </div>
    <div class="tarjeta">
      <h2>Información de la cuenta</h2>
      <div class="detalle-fila"><span class="k">Cliente</span><span class="v">${escapar(cuenta.nombreCliente)}</span></div>
      <div class="detalle-fila"><span class="k">Emisión</span><span class="v">${cuenta.fechaEmision}</span></div>
      <div class="detalle-fila"><span class="k">Vencimiento</span><span class="v">${cuenta.fechaVencimiento}</span></div>
      ${cuenta.observaciones ? `<div class="detalle-fila"><span class="k">Notas</span><span class="v">${escapar(cuenta.observaciones)}</span></div>` : ''}
    </div>
    ${cuenta.saldoPendiente > 0 ? `
    <div class="tarjeta">
      <h2>Registrar abono</h2>
      <label class="obligatorio">Monto</label>
      <input id="ab-monto" type="number" inputmode="decimal" min="0" step="0.01" max="${cuenta.saldoPendiente}">
      <label class="obligatorio">Método</label>
      <select id="ab-metodo">
        <option value="1">Efectivo</option>
        <option value="2">Tarjeta</option>
        <option value="3">Transferencia</option>
        <option value="4">PayJoy</option>
      </select>
      <label>Notas</label>
      <input id="ab-notas" placeholder="Opcional">
      <button id="ab-btn" class="btn btn-verde btn-dinero">Registrar abono</button>
    </div>` : ''}
    <div class="tarjeta">
      <h2>Historial de pagos</h2>
      <div id="ab-historial"><div class="vacio">Cargando...</div></div>
    </div>`;

  cargarHistorialAbonos(id);

  if (cuenta.saldoPendiente > 0) {
    ajustarMetodosDeCobro('ab-metodo');
    document.getElementById('ab-btn').onclick = async (e) => {
      const monto = Number(document.getElementById('ab-monto').value);
      if (!monto || monto <= 0) { mostrarMensaje(root, 'Indica un monto válido.', 'error'); return; }
      if (monto > cuenta.saldoPendiente) { mostrarMensaje(root, 'El monto no puede ser mayor al saldo pendiente.', 'error'); return; }
      const metodoPago = Number(document.getElementById('ab-metodo').value);
      const notas = document.getElementById('ab-notas').value.trim() || null;
      const claveOffline = uuid();

      e.target.disabled = true;
      e.target.innerHTML = '<span class="spinner"></span> Enviando...';
      const qs = new URLSearchParams({ monto: String(monto), metodoPago: String(metodoPago) });
      if (notas) qs.set('notas', notas);
      qs.set('claveOffline', claveOffline);
      try {
        await api('POST', `/api/cuentas-por-cobrar/${id}/pago?${qs.toString()}`, undefined);
        mostrarMensaje(root, 'Abono registrado.', 'ok');
        setTimeout(() => pantallaCuentaDetalle(id), 700);
      } catch (err) {
        if (err.network) {
          const fechaPago = fechaLocalISO(new Date());
          await DB.put('abonos_pendientes', {
            clave: claveOffline,
            creado: new Date().toISOString(),
            fechaPago,
            idcuenta: Number(id),
            noFactura: cuenta.noFactura,
            cliente: cuenta.nombreCliente,
            metodoPago: METODOS_ABONO[metodoPago],
            estado: 'pendiente',
            payload: { idcuenta: Number(id), monto, metodoPago, notas, claveOffline, fechaPago },
          });
          actualizarBarraConexion();
          mostrarMensaje(root, `Sin conexión: el abono de ${formatoDinero(monto)} se guardó en este equipo y se enviará solo al volver la conexión.`, 'info');
          setTimeout(() => navegar('#/pendientes'), 900);
        } else if (err.auth) {
          mostrarMensaje(root, 'La sesión expiró. Inicia sesión de nuevo.', 'error');
          setTimeout(() => navegar('#/login'), 1200);
        } else {
          mostrarMensaje(root, err.message, 'error');
          e.target.disabled = false;
          e.target.textContent = 'Registrar abono';
        }
      }
    };
  }
}

async function cargarHistorialAbonos(id) {
  const cont = document.getElementById('ab-historial');
  try {
    const pagos = await api('GET', `/api/cuentas-por-cobrar/${id}/historial`);
    cont.innerHTML = pagos.length === 0 ? '<div class="vacio">Sin abonos todavía.</div>' : pagos.map(p => `
      <div class="historial-item">
        <div class="historial-comentario">${formatoDinero(p.monto)} · ${escapar(p.metodoPago)}</div>
        <div class="historial-meta">${escapar(p.usuario)} · ${formatoFecha(p.fechaPago)}${p.notas ? ' · ' + escapar(p.notas) : ''}</div>
      </div>`).join('');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

// ── Compras y cuentas por pagar ───────────────────────────────────────────

async function pantallaCompras() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('COMPRAS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver compras.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('shopping-bag') + ' Compras y cuentas por pagar', 'Lo que se les debe a los proveedores', `<button id="cp-nueva" class="btn btn-azul">${ic('plus')} Registrar compra</button>`)}
    <div class="kp-h">
      ${kpiH('c4', 'banknote', '…', 'Por pagar a proveedores', 'cp-k-pend')}
      ${kpiH('c6', 'triangle-alert', '…', 'Vencido', 'cp-k-venc')}
      ${kpiH('c1', 'shopping-bag', '…', 'Compras activas', 'cp-k-n')}
    </div>
    <div class="tarjeta iv-filtros">
      <div class="buscador buscar-ic">${ic('search')}<input id="cp-buscar" placeholder="Buscar por proveedor, sucursal o folio..."></div>
      <div id="cp-lista" style="margin-top:14px;"><div class="vacio">Cargando...</div></div>
    </div>`;

  document.getElementById('cp-nueva').onclick = () => navegar('#/compra-nueva');
  const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
  api('GET', '/api/compras/resumen').then(r => {
    poner('cp-k-pend', formatoDinero(r.totalPendiente));
    poner('cp-k-venc', formatoDinero(r.totalVencido));
    poner('cp-k-n', String(r.comprasActivas));
  }).catch(() => { poner('cp-k-pend', '—'); poner('cp-k-venc', '—'); poner('cp-k-n', '—'); });

  const cont = document.getElementById('cp-lista');
  try {
    const compras = await api('GET', '/api/compras?soloActivas=true');
    compras.sort((a, b) => a.diasVencimiento - b.diasVencimiento);
    const dibujar = () => {
      const q = quitarAcentos(document.getElementById('cp-buscar').value.trim()).toLowerCase();
      const lista = compras.filter(c => !q || quitarAcentos(`${c.nombreProveedor} ${c.nombreTienda} ${c.folioProveedor || ''}`).toLowerCase().includes(q));
      if (lista.length === 0) { cont.innerHTML = `<div class="vacio">${compras.length === 0 ? 'No hay compras pendientes de pago.' : 'No hay compras que mostrar.'}</div>`; return; }
      cont.innerHTML = `
        <div class="tabla-cont"><table class="tabla">
          <thead><tr><th>Proveedor</th><th>Sucursal</th><th>Folio</th><th>Vencimiento</th><th>Días</th><th>Monto total</th><th>Saldo pendiente</th><th>Estado</th></tr></thead>
          <tbody>${lista.map(c => `
            <tr data-id="${c.idcompra}">
              <td class="tabla-nombre">${escapar(c.nombreProveedor)}</td><td>${escapar(c.nombreTienda)}</td><td>${escapar(c.folioProveedor || '—')}</td>
              <td>${escapar(c.fechaVencimiento)}</td>
              <td class="${c.diasVencimiento < 0 ? 'dias-neg' : 'dias-pos'}">${c.diasVencimiento > 0 ? '+' : ''}${c.diasVencimiento}</td>
              <td>${formatoDinero(c.montoTotal)}</td>
              <td class="tabla-precio monto-rojo">${formatoDinero(c.saldoPendiente)}</td>
              <td>${pastillaColor(c.estadoDisplay, c.estadoColor)}</td>
            </tr>`).join('')}</tbody>
        </table></div>
        <div class="inv-tarjetas">${lista.map(c => `
          <div class="orden-item" data-id="${c.idcompra}">
            <div class="orden-cab"><span class="orden-folio">${escapar(c.nombreProveedor)}</span>${pastillaColor(c.estadoDisplay, c.estadoColor)}</div>
            <div class="orden-cliente">${escapar(c.nombreTienda)}${c.folioProveedor ? ' · folio ' + escapar(c.folioProveedor) : ''}</div>
            <div class="orden-meta"><span class="orden-fecha">${textoDias(c.diasVencimiento)}</span><span style="font-weight:700;">${formatoDinero(c.saldoPendiente)}</span></div>
          </div>`).join('')}</div>`;
      cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/compra/' + el.dataset.id));
    };
    document.getElementById('cp-buscar').addEventListener('input', dibujar);
    dibujar();
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function pantallaCompraDetalle(id) {
  const s = Sesion.obtener();
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let compra;
  try {
    compra = await api('GET', '/api/compras/' + id);
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/compras')">Ir a compras</button></div>`;
    return;
  }

  root.innerHTML = `
    <button class="enlace" onclick="navegar('#/compras')" style="margin-bottom:6px;">${ic('arrow-left')} Volver a compras</button>
    ${cabeceraPantalla(escapar(compra.nombreProveedor), escapar(compra.nombreTienda), pastillaColor(compra.estadoDisplay, compra.estadoColor))}
    <div class="kp-h">
      ${kpiH('c1', 'banknote', formatoDinero(compra.montoTotal), 'Monto total')}
      ${kpiH('c3', 'circle-check', formatoDinero(compra.montoPagado), 'Pagado')}
      ${kpiH('c4', 'clock', formatoDinero(compra.saldoPendiente), 'Saldo pendiente')}
    </div>
    <div class="tarjeta">
      <h2>Información de la compra</h2>
      <div class="detalle-fila"><span class="k">Sucursal</span><span class="v">${escapar(compra.nombreTienda)}</span></div>
      ${compra.folioProveedor ? `<div class="detalle-fila"><span class="k">Folio del proveedor</span><span class="v">${escapar(compra.folioProveedor)}</span></div>` : ''}
      <div class="detalle-fila"><span class="k">Fecha</span><span class="v">${compra.fecha}</span></div>
      <div class="detalle-fila"><span class="k">Vencimiento</span><span class="v">${compra.fechaVencimiento}</span></div>
      ${compra.registradoPor ? `<div class="detalle-fila"><span class="k">Registró</span><span class="v">${escapar(compra.registradoPor)}</span></div>` : ''}
      ${compra.observaciones ? `<div class="detalle-fila"><span class="k">Notas</span><span class="v">${escapar(compra.observaciones)}</span></div>` : ''}
    </div>
    <div class="tarjeta">
      <h2>Productos recibidos</h2>
      ${(compra.lineas || []).map(l => `
        <div class="detalle-fila"><span class="k">${escapar(l.nombreProducto)} · ${escapar(l.codpro)} · ${Number(l.cantidad)}</span><span class="v">${formatoDinero(l.subtotal)}</span></div>
      `).join('')}
    </div>
    ${compra.saldoPendiente > 0 ? `
    <div class="tarjeta">
      <h2>Registrar pago</h2>
      <label class="obligatorio">Monto</label>
      <input id="pc-monto" type="number" inputmode="decimal" min="0" step="0.01" max="${compra.saldoPendiente}">
      <label class="obligatorio">Método</label>
      <select id="pc-metodo">
        <option value="1">Efectivo</option>
        <option value="2">Tarjeta</option>
        <option value="3">Transferencia</option>
        <option value="4">PayJoy</option>
      </select>
      <label>Notas</label>
      <input id="pc-notas" placeholder="Opcional">
      <button id="pc-btn" class="btn btn-verde btn-dinero">Registrar pago</button>
    </div>` : ''}
    <div class="tarjeta">
      <h2>Historial de pagos</h2>
      <div id="pc-historial"><div class="vacio">Cargando...</div></div>
    </div>`;

  cargarHistorialCompras(id);

  if (compra.saldoPendiente > 0) {
    ajustarMetodosDeCobro('pc-metodo');
    document.getElementById('pc-btn').onclick = async (e) => {
      const monto = Number(document.getElementById('pc-monto').value);
      if (!monto || monto <= 0) { mostrarMensaje(root, 'Indica un monto válido.', 'error'); return; }
      if (monto > compra.saldoPendiente) { mostrarMensaje(root, 'El monto no puede ser mayor al saldo pendiente.', 'error'); return; }
      const metodoPago = Number(document.getElementById('pc-metodo').value);
      const notas = document.getElementById('pc-notas').value.trim() || null;

      e.target.disabled = true;
      e.target.innerHTML = '<span class="spinner"></span> Enviando...';
      const qs = new URLSearchParams({ monto: String(monto), metodoPago: String(metodoPago) });
      if (notas) qs.set('notas', notas);
      try {
        await api('POST', `/api/compras/${id}/pago?${qs.toString()}`, undefined);
        mostrarMensaje(root, 'Pago registrado.', 'ok');
        setTimeout(() => pantallaCompraDetalle(id), 700);
      } catch (err) {
        mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
        e.target.disabled = false;
        e.target.innerHTML = 'Registrar pago';
      }
    };
  }
}

async function cargarHistorialCompras(id) {
  const cont = document.getElementById('pc-historial');
  try {
    const pagos = await api('GET', `/api/compras/${id}/historial`);
    cont.innerHTML = pagos.length === 0 ? '<div class="vacio">Sin pagos todavía.</div>' : pagos.map(p => `
      <div class="historial-item">
        <div class="historial-comentario">${formatoDinero(p.monto)} · ${escapar(p.metodoPago)}</div>
        <div class="historial-meta">${escapar(p.usuario)} · ${formatoFecha(p.fechaPago)}${p.notas ? ' · ' + escapar(p.notas) : ''}</div>
      </div>`).join('');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function pantallaCompraNueva() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('COMPRAS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para registrar compras.</div>'; return; }
  root.innerHTML = `
    <button class="enlace" id="cn-volver" style="margin-bottom:6px;">${ic('arrow-left')} Volver</button>
    ${cabeceraPantalla(ic('shopping-bag') + ' Registrar compra', 'Lo que se le debe a un proveedor')}
    <div class="tarjeta">
      <label class="obligatorio">Proveedor</label>
      <select id="cn-proveedor"><option>Cargando...</option></select>
      <div id="cn-tienda"></div>
      <label class="obligatorio">Monto total</label>
      <input id="cn-monto" type="number" inputmode="decimal" min="0.01" step="1" placeholder="Lo que se le debe al proveedor por esta compra">
      <label>Folio o factura del proveedor</label>
      <input id="cn-folio" placeholder="Opcional">
      <label>Vencimiento</label>
      <input id="cn-vencimiento" type="date">
      <div class="ayuda">Si no lo indicas, se calcula con los días de crédito del proveedor.</div>
      <label>Notas</label>
      <input id="cn-notas" placeholder="Opcional">
      <div class="ayuda">Una compra es lo que se debe a un proveedor: basta con el monto total. La mercancía se da de alta aparte, en Inventario o en Equipos, que ya guardan el proveedor, la fecha y la hora de cada entrada.</div>
      <button id="cn-guardar" class="btn btn-verde">Registrar compra</button>
    </div>`;

  document.getElementById('cn-volver').onclick = () => navegar('#/compras');

  let codti = s.codti;
  codti = await dibujarSelectorSucursal(document.getElementById('cn-tienda'), s, (nuevo) => { codti = nuevo; });

  const selProveedor = document.getElementById('cn-proveedor');
  try {
    const proveedores = await api('GET', '/api/catalogos/proveedores');
    selProveedor.innerHTML = proveedores.length
      ? proveedores.map(p => `<option value="${p.id}">${escapar(p.nombreCorto || p.nombreFiscal)}</option>`).join('')
      : '<option value="">Sin proveedores activos</option>';
  } catch {
    selProveedor.innerHTML = '<option value="">No se pudo cargar (sin conexión)</option>';
  }

  document.getElementById('cn-guardar').onclick = async (e) => {
    if (!selProveedor.value) { mostrarMensaje(root, 'Elige un proveedor.', 'error'); return; }
    if (codti == null) { mostrarMensaje(root, 'Elige una sucursal.', 'error'); return; }
    const monto = Number(document.getElementById('cn-monto').value);
    if (!(monto > 0)) { mostrarMensaje(root, 'Indica el monto total de la compra.', 'error'); return; }
    const payload = {
      idProveedor: Number(selProveedor.value),
      codti,
      montoTotal: monto,
      folioProveedor: document.getElementById('cn-folio').value.trim() || null,
      fechaVencimiento: document.getElementById('cn-vencimiento').value || null,
      observaciones: document.getElementById('cn-notas').value.trim() || null,
    };
    e.target.disabled = true;
    e.target.innerHTML = '<span class="spinner"></span> Guardando...';
    try {
      const compra = await api('POST', '/api/compras', payload);
      mostrarMensaje(root, 'Compra registrada.', 'ok');
      setTimeout(() => navegar('#/compra/' + compra.idcompra), 700);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
      e.target.textContent = 'Registrar compra';
    }
  };
}

// ── Garantías ────────────────────────────────────────────────────────────

const GARANTIA_TRANSICIONES = {
  1: [2, 8], 2: [3], 3: [4, 8], 4: [5], 5: [6, 7, 8], 6: [9], 7: [9], 8: [9, 10], 9: [10], 10: [11],
};
const GARANTIA_PASOS_SUCURSAL = new Set(['1>2', '1>8', '8>10', '9>10', '10>11']);
const GARANTIA_NOMBRES = {
  1: 'Recibido en sucursal', 2: 'En tránsito a bodega', 3: 'Recibido en bodega', 4: 'En tránsito al proveedor',
  5: 'En el proveedor', 6: 'Reparado', 7: 'Cambio físico', 8: 'Rechazado', 9: 'Viaje de retorno',
  10: 'Listo para entrega', 11: 'Entregado',
};

function pastillaGarantia(g) {
  if (g.vencida) return '<span class="pastilla error">' + ic('triangle-alert') + ' Vencida</span>';
  const clave = g.estado === 11 ? 'entregada' : g.estado === 8 ? 'cancelada' : g.estado >= 9 ? 'lista' : g.estado === 1 ? 'recibida' : 'reparacion';
  return `<span class="pastilla ${clave}">${escapar(g.estadoDisplay)}</span>`;
}

async function pantallaGarantias() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('GARANTIAS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver garantías.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('shield-check') + ' Garantías', 'Reclamos de garantía y su viaje al proveedor', `<button id="ga-nueva" class="btn btn-azul">${ic('plus')} Recibir garantía</button>`)}
    <div id="ga-form" class="oculto"></div>
    <div class="kp-h">
      ${kpiH('c1', 'shield-check', '…', 'Abiertas', 'ga-k-abiertas')}
      ${kpiH('c6', 'triangle-alert', '…', 'Vencidas', 'ga-k-venc')}
      ${kpiH('c4', 'truck', '…', 'Con el proveedor', 'ga-k-prov')}
      ${kpiH('c3', 'circle-check', '…', 'Listas para entregar', 'ga-k-lista')}
    </div>
    <div class="tarjeta iv-filtros">
      <div class="iv-filtros-fila fila-2">
        <div class="buscador buscar-ic">${ic('search')}<input id="ga-folio" placeholder="Buscar por folio, producto, IMEI o cliente..." autocapitalize="characters"></div>
        <div class="segmentado" style="margin:0;">
          <button id="ga-seg-abiertas" class="activo">Abiertas</button>
          <button id="ga-seg-todas">Todas</button>
        </div>
      </div>
      <div id="ga-resultado"></div>
      <div id="ga-lista" style="margin-top:14px;"><div class="vacio">Cargando...</div></div>
    </div>`;

  document.getElementById('ga-nueva').onclick = () => formularioNuevaGarantia(document.getElementById('ga-form'), (g) => navegar('#/garantia/' + g.idgarantia));
  const cont = document.getElementById('ga-lista');
  let todas = [];
  try {
    todas = await api('GET', '/api/garantias');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    return;
  }
  const abierta = (g) => g.estado !== 11 && g.estado !== 8;
  const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = String(v); };
  const abiertas = todas.filter(abierta);
  poner('ga-k-abiertas', abiertas.length);
  poner('ga-k-venc', abiertas.filter(g => g.vencida).length);
  poner('ga-k-prov', abiertas.filter(g => g.estadoDisplay === 'En el proveedor').length);
  poner('ga-k-lista', abiertas.filter(g => g.estadoDisplay === 'Listo para entrega').length);

  const segAbiertas = document.getElementById('ga-seg-abiertas');
  const segTodas = document.getElementById('ga-seg-todas');
  let soloAbiertas = true;
  const dibujar = () => {
    const q = quitarAcentos(document.getElementById('ga-folio').value.trim()).toLowerCase();
    const lista = (soloAbiertas ? abiertas : todas).filter(g => !q || quitarAcentos(`${g.folio} ${g.nombreProducto} ${g.imei || ''} ${g.nombreContacto || ''} ${g.telefonoContacto || ''}`).toLowerCase().includes(q));
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">No hay garantías que mostrar.</div>'; return; }
    cont.innerHTML = `
      <div class="tabla-cont"><table class="tabla">
        <thead><tr><th>Folio</th><th>Sucursal</th><th>Producto</th><th>IMEI / Serie</th><th>Cliente</th><th>Límite</th><th>Días</th><th>Estado</th></tr></thead>
        <tbody>${lista.map(g => `
          <tr data-id="${g.idgarantia}">
            <td>${escapar(g.folio)}</td><td>${escapar(g.nombreTienda)}</td>
            <td class="tabla-nombre celda-corta" title="${escapar(g.nombreProducto)}">${escapar(g.nombreProducto)}</td>
            <td>${escapar(g.imei || '—')}</td><td>${escapar(g.nombreContacto || '—')}</td>
            <td>${escapar(g.fechaLimiteSolucion || '—')}</td>
            <td class="${g.diasRestantes != null && g.diasRestantes < 0 ? 'dias-neg' : ''}">${g.diasRestantes != null ? (g.diasRestantes < 0 ? 'vencida (' + Math.abs(g.diasRestantes) + ')' : g.diasRestantes + ' días') : '—'}</td>
            <td>${pastillaGarantia(g)}</td>
          </tr>`).join('')}</tbody>
      </table></div>
      <div class="inv-tarjetas">${lista.map(itemGarantia).join('')}</div>`;
    cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/garantia/' + el.dataset.id));
  };
  const inputBuscar = document.getElementById('ga-folio');
  inputBuscar.addEventListener('input', dibujar);
  // Enter con un folio que no está en la lista (otra sucursal o ya cerrada): se busca directo en el servidor
  inputBuscar.addEventListener('keydown', async (e) => {
    if (e.key !== 'Enter') return;
    const folio = inputBuscar.value.trim().toUpperCase();
    if (!/^GAR-\d+$/.test(folio) || todas.some(g => g.folio === folio)) return;
    const out = document.getElementById('ga-resultado');
    try {
      const g = await api('GET', '/api/garantias/folio/' + encodeURIComponent(folio));
      navegar('#/garantia/' + g.idgarantia);
    } catch (err) {
      out.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  });
  segAbiertas.onclick = () => { soloAbiertas = true; segAbiertas.classList.add('activo'); segTodas.classList.remove('activo'); dibujar(); };
  segTodas.onclick = () => { soloAbiertas = false; segTodas.classList.add('activo'); segAbiertas.classList.remove('activo'); dibujar(); };
  dibujar();
}

function itemGarantia(g) {
  return `
    <div class="orden-item" data-id="${g.idgarantia}">
      <div class="orden-cab">
        <span class="orden-folio">${escapar(g.folio)}</span>
        ${pastillaGarantia(g)}
      </div>
      <div class="orden-equipo">${escapar(g.nombreProducto)}</div>
      <div class="orden-cliente">${escapar(g.nombreContacto || '')} · ${escapar(g.nombreTienda)}</div>
      <div class="orden-meta">
        <span class="orden-fecha">${formatoFecha(g.fechaIngreso)}</span>
        <span style="font-size:12px; color:var(--gris);">${g.diasRestantes != null ? (g.diasRestantes < 0 ? Math.abs(g.diasRestantes) + ' días vencida' : g.diasRestantes + ' días restantes') : ''}</span>
      </div>
    </div>`;
}

async function pantallaGarantiaDetalle(id) {
  const s = Sesion.obtener();
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let g;
  try {
    g = await api('GET', '/api/garantias/' + id);
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/garantias')">Ir a garantías</button></div>`;
    return;
  }

  root.innerHTML = `
    <button class="enlace" onclick="navegar('#/garantias')" style="margin-bottom:6px;">${ic('arrow-left')} Volver a garantías</button>
    ${cabeceraPantalla(escapar(g.folio), `${escapar(g.nombreProducto)} · ingresó ${formatoFecha(g.fechaIngreso)}`, pastillaGarantia(g))}
    <div class="tarjeta">
      <h2>Información de la garantía</h2>
      ${g.vitrina ? `<div class="detalle-fila"><span class="k">Origen</span><span class="v">De las existencias: no se había vendido; mientras está fuera no cuenta en el inventario</span></div>`
        : g.ventaAnterior ? `<div class="detalle-fila"><span class="k">Compra</span><span class="v">Sistema anterior${g.folioVentaAnterior ? ' · ticket ' + escapar(g.folioVentaAnterior) : ''} · ${escapar(g.fechaVentaOriginal || '—')} · cubría hasta ${escapar(g.garantiaVigenteHasta || '—')}</span></div>`
        : `<div class="detalle-fila"><span class="k">Venta</span><span class="v">#${g.idventa}${g.fechaVentaOriginal ? ' · ' + escapar(g.fechaVentaOriginal) : ''}</span></div>`}
      <div class="detalle-fila"><span class="k">Producto</span><span class="v">${escapar(g.nombreProducto)}</span></div>
      <div class="detalle-fila"><span class="k">IMEI/Serie</span><span class="v">${escapar(g.imei || '—')}</span></div>
      ${g.vitrina ? '' : `<div class="detalle-fila"><span class="k">Contacto</span><span class="v">${escapar(g.nombreContacto || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Teléfono</span><span class="v">${escapar(g.telefonoContacto || '—')}</span></div>`}
      <div class="detalle-fila"><span class="k">Sucursal</span><span class="v">${escapar(g.nombreTienda)}</span></div>
      <div class="detalle-fila"><span class="k">Falla reportada</span><span class="v">${escapar(g.fallaReportada)}</span></div>
      <div class="detalle-fila"><span class="k">Proveedor</span><span class="v">${escapar(g.proveedor || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Fecha límite</span><span class="v">${g.fechaLimiteSolucion || '—'}</span></div>
      ${g.imeiReemplazo ? `<div class="detalle-fila"><span class="k">IMEI de reemplazo</span><span class="v">${escapar(g.imeiReemplazo)}</span></div>` : ''}
    </div>
    <div id="gd-acciones" class="tarjeta oculto">
      <h2>Avanzar estado</h2>
      <div class="grupo-botones" id="gd-botones"></div>
      <div id="gd-form" class="oculto" style="margin-top:10px;"></div>
    </div>
    <div class="tarjeta">
      <h2>Bitácora</h2>
      ${(g.historial || []).slice().reverse().map(h => `
        <div class="historial-item">
          <div class="historial-comentario">${escapar(h.estadoDisplay)}${h.comentario ? ': ' + escapar(h.comentario) : ''}</div>
          <div class="historial-meta">${escapar(h.nombreUsuario)} · ${formatoFecha(h.fecha)}</div>
        </div>`).join('') || '<div class="vacio">Sin movimientos.</div>'}
    </div>`;

  const siguientes = GARANTIA_TRANSICIONES[g.estado] || [];
  const permitidos = SUPERIOR.includes(s.rol) ? siguientes : siguientes.filter(h => GARANTIA_PASOS_SUCURSAL.has(g.estado + '>' + h));
  if (permitidos.length === 0) return;

  const contAcc = document.getElementById('gd-acciones');
  contAcc.classList.remove('oculto');
  const botones = document.getElementById('gd-botones');
  botones.innerHTML = permitidos.map(h => `<button class="btn btn-azul" data-hacia="${h}">${escapar(GARANTIA_NOMBRES[h])}</button>`).join('');
  botones.querySelectorAll('button').forEach(b => b.onclick = () => mostrarFormularioAvance(id, Number(b.dataset.hacia)));
}

function mostrarFormularioAvance(id, hacia) {
  const necesitaComentario = [6, 7, 8].includes(hacia); // Reparado, Cambio físico, Rechazado
  const esCambioFisico = hacia === 7;
  const cont = document.getElementById('gd-form');
  cont.classList.remove('oculto');
  cont.innerHTML = `
    <label${necesitaComentario ? ' class="obligatorio"' : ''}>${hacia === 8 ? 'Motivo del rechazo' : 'Comentario'}</label>
    <textarea id="gf-comentario" placeholder="${necesitaComentario ? 'Obligatorio para este paso' : 'Opcional'}"></textarea>
    ${esCambioFisico ? '<label class="obligatorio">IMEI/serie del equipo nuevo</label><input id="gf-imei">' : ''}
    <button id="gf-guardar" class="btn btn-verde">Confirmar: ${escapar(GARANTIA_NOMBRES[hacia])}</button>`;
  document.getElementById('gf-guardar').onclick = async (e) => {
    const comentario = document.getElementById('gf-comentario').value.trim();
    if (necesitaComentario && !comentario) { mostrarMensaje(root, 'El comentario es obligatorio para este paso.', 'error'); return; }
    const imeiReemplazo = esCambioFisico ? document.getElementById('gf-imei').value.trim() : null;
    if (esCambioFisico && !imeiReemplazo) { mostrarMensaje(root, 'Indica el IMEI/serie del equipo nuevo.', 'error'); return; }
    e.target.disabled = true;
    try {
      await api('POST', `/api/garantias/${id}/avanzar`, { estado: hacia, comentario: comentario || null, imeiReemplazo });
      pantallaGarantiaDetalle(id);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión: esta acción necesita conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

// ── Reportes de ventas ───────────────────────────────────────────────────

async function pantallaReportes() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('VENTA_HISTORIAL', 'REPORTES_GERENCIA')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver reportes.</div>'; return; }
  const veCaja = Sesion.tiene('REPORTES_CONSOLIDADOS');
  const veResultados = Sesion.tiene('REPORTES_GERENCIA');
  root.innerHTML = `
    ${cabeceraPantalla(ic('chart-column') + ' Reportes', 'Ventas, resultados, resumen gerencial, productos rezagados y caja')}
    <div class="segmentado">
      <button id="rp-tab-ventas" class="activo">Ventas</button>
      ${veResultados ? '<button id="rp-tab-resultados">Resultados</button>' : ''}
      <button id="rp-tab-gerencial">Gerencial</button>
      ${veResultados ? '<button id="rp-tab-payjoy">PayJoy</button>' : ''}
      <button id="rp-tab-rezagados">Rezagados</button>
      ${veCaja ? '<button id="rp-tab-caja">Caja</button>' : ''}
    </div>
    <div id="rp-panel-ventas">
      <div id="rp-tienda"></div>
      <div class="segmentado">
        <button id="rp-hoy" class="activo">Hoy</button>
        <button id="rp-7dias">7 días</button>
        <button id="rp-mes">Este mes</button>
      </div>
      <div id="rp-resumen"></div>
      <div id="rp-lista" style="margin-top:10px;"></div>
    </div>
    ${veResultados ? '<div id="rp-panel-resultados" class="oculto"></div>' : ''}
    <div id="rp-panel-gerencial" class="oculto"></div>
    ${veResultados ? '<div id="rp-panel-payjoy" class="oculto"></div>' : ''}
    <div id="rp-panel-rezagados" class="oculto"></div>
    ${veCaja ? '<div id="rp-panel-caja" class="oculto"></div>' : ''}`;

  const paneles = {
    ventas: { tab: document.getElementById('rp-tab-ventas'), panel: document.getElementById('rp-panel-ventas') },
    ...(veResultados ? { resultados: { tab: document.getElementById('rp-tab-resultados'), panel: document.getElementById('rp-panel-resultados'), iniciar: () => iniciarReporteResultados(paneles.resultados.panel, s) } } : {}),
    gerencial: { tab: document.getElementById('rp-tab-gerencial'), panel: document.getElementById('rp-panel-gerencial'), iniciar: () => iniciarReporteGerencial(paneles.gerencial.panel, s) },
    rezagados: { tab: document.getElementById('rp-tab-rezagados'), panel: document.getElementById('rp-panel-rezagados'), iniciar: () => iniciarReporteRezagados(paneles.rezagados.panel, s) },
  };
  if (veResultados) paneles.payjoy = { tab: document.getElementById('rp-tab-payjoy'), panel: document.getElementById('rp-panel-payjoy'), iniciar: () => iniciarReportePayjoy(paneles.payjoy.panel, s) };
  if (veCaja) paneles.caja = { tab: document.getElementById('rp-tab-caja'), panel: document.getElementById('rp-panel-caja'), iniciar: () => iniciarCajaConsolidada(paneles.caja.panel) };

  Object.entries(paneles).forEach(([clave, p]) => {
    p.tab.onclick = () => {
      Object.values(paneles).forEach(o => { o.tab.classList.remove('activo'); o.panel.classList.add('oculto'); });
      p.tab.classList.add('activo'); p.panel.classList.remove('oculto');
      if (p.iniciar && !p.listo) { p.listo = true; p.iniciar(); }
    };
  });

  let codti = s.codti;
  const contTienda = document.getElementById('rp-tienda');
  if (SUPERIOR.includes(s.rol)) {
    contTienda.innerHTML = `<label class="obligatorio">Sucursal</label><select id="rp-codti"><option>Cargando...</option></select>`;
    try {
      const tiendas = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen);
      const sel = document.getElementById('rp-codti');
      sel.innerHTML = tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
      codti = tiendas.find(t => t.codti === s.codti)?.codti ?? tiendas[0]?.codti;
      if (codti != null) sel.value = codti;
      sel.onchange = () => { codti = Number(sel.value); cargar(); };
    } catch {
      contTienda.innerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    }
  } else {
    contTienda.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
  }

  const botonesPeriodo = { hoy: document.getElementById('rp-hoy'), '7dias': document.getElementById('rp-7dias'), mes: document.getElementById('rp-mes') };
  let periodo = 'hoy';
  function rangoDe(periodo) {
    const ahora = new Date();
    const hasta = fechaLocalISO(ahora);
    let desde;
    if (periodo === 'hoy') { const d = new Date(ahora); d.setHours(0, 0, 0, 0); desde = fechaLocalISO(d); }
    else if (periodo === '7dias') { const d = new Date(ahora); d.setDate(d.getDate() - 6); d.setHours(0, 0, 0, 0); desde = fechaLocalISO(d); }
    else { const d = new Date(ahora.getFullYear(), ahora.getMonth(), 1); desde = fechaLocalISO(d); }
    return { desde, hasta };
  }

  async function cargar() {
    if (codti == null) return;
    Object.values(botonesPeriodo).forEach(b => b.classList.remove('activo'));
    botonesPeriodo[periodo].classList.add('activo');
    const resumenEl = document.getElementById('rp-resumen');
    const listaEl = document.getElementById('rp-lista');
    resumenEl.innerHTML = '<div class="vacio">Cargando...</div>';
    listaEl.innerHTML = '';
    try {
      const { desde, hasta } = rangoDe(periodo);
      const ventas = await api('GET', `/api/ventas/tienda/${codti}?desde=${encodeURIComponent(desde)}&hasta=${encodeURIComponent(hasta)}`);
      const completadas = ventas.filter(v => v.descripcionEstado !== 'Cancelada');
      const total = completadas.reduce((sum, v) => sum + Number(v.total || 0), 0);
      resumenEl.innerHTML = `
        <div class="kp-h">
          ${kpiH('c3', 'banknote', formatoDinero(total), 'Total de ventas')}
          ${kpiH('c1', 'receipt', String(completadas.length), 'Transacciones')}
          ${kpiH('c4', 'trending-up', formatoDinero(completadas.length ? total / completadas.length : 0), 'Ticket promedio')}
        </div>`;
      if (ventas.length === 0) { listaEl.innerHTML = '<div class="tarjeta"><h2>Detalle de ventas</h2><div class="vacio">Sin ventas en este periodo.</div></div>'; return; }
      listaEl.innerHTML = '<div class="tarjeta"><h2>Detalle de ventas</h2>' + ventas.slice(0, 60).map(v => `
        <div class="orden-item">
          <div class="orden-cab">
            <span class="orden-folio">${v.folioLocal || ('Venta #' + v.idventa)}</span>
            <span class="pastilla ${v.descripcionEstado === 'Cancelada' ? 'cancelada' : 'lista'}">${escapar(v.descripcionEstado)}</span>
          </div>
          <div class="orden-equipo">${escapar(v.nombreCliente || 'Sin cliente')} · ${escapar(v.descripcionMetodoPago)}</div>
          <div class="orden-meta">
            <span class="orden-fecha">${formatoFecha(v.fechaVenta)} · ${escapar(v.nombreVendedor || '')}</span>
            <span style="font-weight:700;">${formatoDinero(v.total)}</span>
          </div>
        </div>`).join('') + '</div>';
    } catch (err) {
      resumenEl.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }
  botonesPeriodo.hoy.onclick = () => { periodo = 'hoy'; cargar(); };
  botonesPeriodo['7dias'].onclick = () => { periodo = '7dias'; cargar(); };
  botonesPeriodo.mes.onclick = () => { periodo = 'mes'; cargar(); };
  cargar();
}

/** Fecha local (sin hora) en formato YYYY-MM-DD, como la espera el reporte gerencial. */
function fechaISOCorta(d) { const pad = n => String(n).padStart(2, '0'); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; }

/** Última semana completa de martes a lunes (la que terminó el lunes más reciente anterior a hoy), como fechas YYYY-MM-DD. */
function semanaPayjoy() {
  const lunes = new Date(); lunes.setDate(lunes.getDate() - 1);
  while (lunes.getDay() !== 1) lunes.setDate(lunes.getDate() - 1);
  const martes = new Date(lunes); martes.setDate(martes.getDate() - 6);
  return { desde: fechaISOCorta(martes), hasta: fechaISOCorta(lunes) };
}

/** Pestaña "PayJoy" de Reportes: equipos vendidos a crédito PayJoy y, aparte, los pagos que los clientes hicieron en tienda. */
async function iniciarReportePayjoy(cont, s) {
  const sem = semanaPayjoy();
  cont.innerHTML = `
    <div id="pj-tienda"></div>
    <div class="fila" style="align-items:flex-end;">
      <div style="flex:1;"><label>Desde</label><input id="pj-desde" type="date" value="${sem.desde}"></div>
      <div style="flex:1;"><label>Hasta</label><input id="pj-hasta" type="date" value="${sem.hasta}"></div>
      <button id="pj-ver" class="btn btn-azul btn-chico">Ver</button>
    </div>
    <div class="ayuda" style="margin:6px 0 10px;">Por omisión: la última semana de martes a lunes. <a href="#" id="pj-semana">Volver a esa semana</a></div>
    <div id="pj-cuerpo"></div>`;

  let codti = SUPERIOR.includes(s.rol) ? null : s.codti;
  const contTienda = document.getElementById('pj-tienda');
  if (SUPERIOR.includes(s.rol)) {
    contTienda.innerHTML = `<label class="obligatorio">Sucursal</label><select id="pj-codti"><option value="">Todas las sucursales</option></select>`;
    try {
      const tiendas = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen);
      const sel = document.getElementById('pj-codti');
      sel.innerHTML += tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
      sel.onchange = () => { codti = sel.value ? Number(sel.value) : null; cargar(); };
    } catch {
      contTienda.innerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    }
  } else {
    contTienda.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
  }

  const diaCorto = iso => iso ? new Date(iso + 'T00:00:00').toLocaleDateString('es-MX', { weekday: 'short', day: '2-digit', month: 'short' }) : '';
  let ultimo = null;

  async function cargar() {
    const cuerpo = document.getElementById('pj-cuerpo');
    const desde = document.getElementById('pj-desde').value, hasta = document.getElementById('pj-hasta').value;
    if (!desde || !hasta) { cuerpo.innerHTML = '<div class="mensaje error">Elige las dos fechas.</div>'; return; }
    cuerpo.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      const qs = new URLSearchParams({ desde, hasta });
      if (codti != null) qs.set('codti', String(codti));
      const r = await api('GET', `/api/reportes/payjoy-semanal?${qs.toString()}`);
      ultimo = r;
      const v = r.ventas, p = r.pagos;
      cuerpo.innerHTML = `
        <div class="kp" style="margin-bottom:14px;">
          <div class="kpi"><b class="c1">${ic('smartphone')}</b><small>Equipos a PayJoy</small><strong>${v.totalEquipos}</strong></div>
          <div class="kpi"><b class="c2">${ic('banknote')}</b><small>Enganches</small><strong>${formatoDinero(v.totalEnganche)}</strong></div>
          <div class="kpi"><b class="c3">${ic('receipt')}</b><small>Pagos recibidos</small><strong>${p.totalOperaciones}</strong></div>
          <div class="kpi"><b class="c4">${ic('credit-card')}</b><small>Monto de pagos</small><strong>${formatoDinero(p.totalMonto)}</strong></div>
        </div>
        <div class="tarjeta">
          <h2 style="margin-top:0;">Equipos vendidos a crédito PayJoy</h2>
          ${v.devueltos ? `<div class="ayuda">${v.devueltos} equipo(s) devuelto(s): aparecen marcados y no se cuentan.</div>` : ''}
          ${r.comparativo ? v.porTienda.map(t => `
            <div class="detalle-fila"><span class="k">${escapar(t.nombreTienda)} · ${t.equipos} equipo(s)</span>
            <span class="v">${formatoDinero(t.enganche)} de enganche</span></div>`).join('') : ''}
          ${v.equipos.length === 0 ? '<div class="vacio">No hubo ventas PayJoy en este periodo.</div>' : v.equipos.map(e => `
            <div class="detalle-fila" ${e.devuelto ? 'style="opacity:.55;"' : ''}>
              <span class="k">${escapar(e.equipo)}${e.devuelto ? ' (devuelto)' : ''}<br><small class="ayuda">${formatoFecha(e.fecha)} · ${escapar(e.nombreTienda)} · IMEI ${escapar(e.imei || '—')}<br>${escapar(e.cliente || 'Sin cliente')} · vendió ${escapar(e.vendedor)}</small></span>
              <span class="v">${formatoDinero(e.precio)}<br><small class="ayuda">enganche ${formatoDinero(e.enganche)} · ${e.plazoMeses ?? '—'} meses</small></span>
            </div>`).join('')}
        </div>
        <div class="tarjeta">
          <h2 style="margin-top:0;">Pagos recibidos de clientes</h2>
          <div class="ayuda">Lo que se captura como «Pagos PayJoy» en el corte de servicios; va aparte de las ventas.</div>
          ${r.comparativo ? p.porTienda.map(t => `
            <div class="detalle-fila"><span class="k">${escapar(t.nombreTienda)} · ${t.operaciones} pago(s)</span><span class="v">${formatoDinero(t.monto)}</span></div>`).join('') : ''}
          ${p.porDia.length === 0 ? '<div class="vacio">No hay pagos capturados en este periodo.</div>' : `
            <div style="margin-top:8px;font-weight:600;">Por día</div>
            ${p.porDia.map(d => `
              <div class="detalle-fila"><span class="k">${escapar(diaCorto(d.fecha))} · ${escapar(d.nombreTienda)} · ${d.operaciones} pago(s)</span><span class="v">${formatoDinero(d.monto)}</span></div>`).join('')}`}
        </div>
        <button id="pj-csv" class="btn btn-gris btn-chico">${ic('download')} Exportar CSV</button>`;
      document.getElementById('pj-csv').onclick = () => {
        const filas = [['EQUIPOS VENDIDOS A CREDITO PAYJOY'], ['Fecha', 'Sucursal', 'Equipo', 'IMEI', 'Cliente', 'Vendedor', 'Precio', 'Enganche', 'Meses', 'Estado']];
        ultimo.ventas.equipos.forEach(e => filas.push([formatoFecha(e.fecha), e.nombreTienda, e.equipo, e.imei, e.cliente, e.vendedor, e.precio, e.enganche, e.plazoMeses, e.devuelto ? 'Devuelto' : '']));
        filas.push([], ['PAGOS RECIBIDOS DE CLIENTES'], ['Día', 'Sucursal', 'Pagos', 'Monto']);
        ultimo.pagos.porDia.forEach(d => filas.push([d.fecha, d.nombreTienda, d.operaciones, d.monto]));
        descargarCSV(`payjoy_${desde}_al_${hasta}.csv`, filas);
      };
    } catch (err) {
      cuerpo.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }
  document.getElementById('pj-ver').onclick = cargar;
  document.getElementById('pj-semana').onclick = (e) => {
    e.preventDefault();
    const w = semanaPayjoy();
    document.getElementById('pj-desde').value = w.desde; document.getElementById('pj-hasta').value = w.hasta;
    cargar();
  };
  cargar();
}

/** Pestaña "Gerencial" de Reportes: comparativo entre sucursales, utilidad, más vendidos y valor del inventario. */
async function iniciarReporteGerencial(cont, s) {
  cont.innerHTML = `
    <div id="rg-tienda"></div>
    <div class="segmentado">
      <button id="rg-hoy" class="activo">Hoy</button>
      <button id="rg-7dias">7 días</button>
      <button id="rg-mes">Este mes</button>
    </div>
    <div id="rg-resumen"></div>
    <div id="rg-comparativo"></div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Más vendidos</h2>
      <div class="segmentado">
        <button id="rg-seg-cantidad" class="activo">Por piezas</button>
        <button id="rg-seg-monto">Por monto</button>
      </div>
      <label style="display:flex; gap:8px; align-items:center; margin:10px 0 6px;"><input type="checkbox" id="rg-solo-equipos" style="width:auto;"> Solo equipos (celulares y tablets)</label>
      <div id="rg-top"></div>
    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Valor del inventario</h2>
      <div class="ayuda">A costo y a precio de venta, con lo que hay hoy (no depende del periodo de arriba).</div>
      <div id="rg-inventario"></div>
    </div>`;

  let codti = SUPERIOR.includes(s.rol) ? null : s.codti;
  const contTienda = document.getElementById('rg-tienda');
  if (SUPERIOR.includes(s.rol)) {
    contTienda.innerHTML = `<label class="obligatorio">Sucursal</label><select id="rg-codti"><option value="">Todas (comparativo)</option></select>`;
    try {
      const tiendas = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen);
      const sel = document.getElementById('rg-codti');
      sel.innerHTML += tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
      sel.onchange = () => { codti = sel.value ? Number(sel.value) : null; cargar(); };
    } catch {
      contTienda.innerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    }
  } else {
    contTienda.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
  }

  const botonesPeriodo = { hoy: document.getElementById('rg-hoy'), '7dias': document.getElementById('rg-7dias'), mes: document.getElementById('rg-mes') };
  let periodo = 'hoy';
  function rangoDe(periodo) {
    const hoy = new Date();
    const hasta = fechaISOCorta(hoy);
    let d = new Date(hoy);
    if (periodo === '7dias') d.setDate(d.getDate() - 6);
    else if (periodo === 'mes') d = new Date(hoy.getFullYear(), hoy.getMonth(), 1);
    return { desde: fechaISOCorta(d), hasta };
  }

  let ultimoReporte = null;
  let ordenTop = 'cantidad';
  let soloEquipos = false;

  function dibujarTop() {
    const lista = ultimoReporte ? (ordenTop === 'cantidad' ? ultimoReporte.topPorCantidad : ultimoReporte.topPorMonto) : [];
    const cont = document.getElementById('rg-top');
    cont.innerHTML = lista.length === 0 ? `<div class="vacio">${soloEquipos ? 'No se vendieron equipos en este periodo.' : 'Sin ventas en este periodo.'}</div>` : lista.map((p, i) => `
      <div class="detalle-fila">
        <span class="k">${i + 1}. ${escapar(p.nombreProducto)}</span>
        <span class="v">${Number(p.unidades)} pza · ${formatoDinero(p.montoVenta)}</span>
      </div>`).join('');
  }
  document.getElementById('rg-solo-equipos').onchange = (e) => { soloEquipos = e.target.checked; cargar(); };
  document.getElementById('rg-seg-cantidad').onclick = (e) => {
    ordenTop = 'cantidad'; e.target.classList.add('activo'); document.getElementById('rg-seg-monto').classList.remove('activo'); dibujarTop();
  };
  document.getElementById('rg-seg-monto').onclick = (e) => {
    ordenTop = 'monto'; e.target.classList.add('activo'); document.getElementById('rg-seg-cantidad').classList.remove('activo'); dibujarTop();
  };

  async function cargar() {
    Object.values(botonesPeriodo).forEach(b => b.classList.remove('activo'));
    botonesPeriodo[periodo].classList.add('activo');
    const resumenEl = document.getElementById('rg-resumen');
    const compEl = document.getElementById('rg-comparativo');
    const invEl = document.getElementById('rg-inventario');
    resumenEl.innerHTML = '<div class="vacio">Cargando...</div>';
    compEl.innerHTML = ''; invEl.innerHTML = ''; document.getElementById('rg-top').innerHTML = '';
    try {
      const { desde, hasta } = rangoDe(periodo);
      const qs = new URLSearchParams({ desde, hasta });
      if (codti != null) qs.set('codti', String(codti));
      if (soloEquipos) { qs.set('soloEquipos', 'true'); qs.set('limite', '20'); }
      const r = await api('GET', `/api/reportes/gerencial?${qs.toString()}`);
      ultimoReporte = r;

      resumenEl.innerHTML = `
        <div class="kp" style="margin-bottom:14px;">
          <div class="kpi"><b class="c1">${ic('receipt')}</b><small>Ventas</small><strong>${r.totalVentas}</strong></div>
          <div class="kpi"><b class="c2">${ic('shopping-cart')}</b><small>Vendido</small><strong>${formatoDinero(r.totalVenta)}</strong></div>
          <div class="kpi"><b class="c3">${ic('trending-up')}</b><small>Utilidad</small><strong>${formatoDinero(r.totalUtilidad)}</strong></div>
          <div class="kpi"><b class="c4">${ic('chart-column')}</b><small>Margen</small><strong>${Number(r.margenPorciento)}%</strong></div>
        </div>`;

      if (r.comparativo) {
        compEl.innerHTML = `
          <div class="tarjeta">
            <h2 style="margin-top:0;">Comparativo por sucursal</h2>
            ${r.porTienda.map(t => `
              <div class="detalle-fila">
                <span class="k">${escapar(t.nombreTienda)} · ${t.numVentas} ${t.numVentas === 1 ? 'venta' : 'ventas'}</span>
                <span class="v">${formatoDinero(t.totalVenta)} <span class="ayuda" style="font-weight:400;">(${Number(t.margenPorciento)}% margen)</span></span>
              </div>`).join('')}
          </div>`;
      }

      invEl.innerHTML = `
        ${r.inventario.length > 1 ? r.inventario.map(t => `
          <div class="detalle-fila">
            <span class="k">${escapar(t.nombreTienda)} · ${t.numProductos} artículos</span>
            <span class="v">${formatoDinero(t.valorCosto)} costo</span>
          </div>`).join('') : ''}
        <div class="fila" style="margin-top:8px;">
          <div class="tarjeta" style="text-align:center; margin-bottom:0;"><div class="ayuda">Valor a costo</div><div style="font-size:16px; font-weight:700;">${formatoDinero(r.inventarioValorCosto)}</div></div>
          <div class="tarjeta" style="text-align:center; margin-bottom:0;"><div class="ayuda">Valor a venta</div><div style="font-size:16px; font-weight:700;">${formatoDinero(r.inventarioValorVenta)}</div></div>
        </div>`;

      dibujarTop();
    } catch (err) {
      resumenEl.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }
  botonesPeriodo.hoy.onclick = () => { periodo = 'hoy'; cargar(); };
  botonesPeriodo['7dias'].onclick = () => { periodo = '7dias'; cargar(); };
  botonesPeriodo.mes.onclick = () => { periodo = 'mes'; cargar(); };
  cargar();
}

/** Pestaña "Rezagados" de Reportes: equipos disponibles que llevan mucho sin venderse, o marcados a mano. */
async function iniciarReporteRezagados(cont, s) {
  cont.innerHTML = `
    <div id="rz-tienda"></div>
    <div class="fila" style="align-items:flex-end;">
      <div style="flex:1;">
        <label>Días sin venderse</label>
        <input id="rz-dias" type="number" min="1" value="60">
      </div>
      <button id="rz-buscar" class="btn btn-azul btn-chico">${ic('search')} Buscar</button>
    </div>
    <div id="rz-resumen"></div>
    <div id="rz-lista" style="margin-top:10px;"></div>`;

  let codti = SUPERIOR.includes(s.rol) ? null : s.codti;
  const contTienda = document.getElementById('rz-tienda');
  if (SUPERIOR.includes(s.rol)) {
    contTienda.innerHTML = `<label class="obligatorio">Sucursal</label><select id="rz-codti"><option value="">Todas</option></select>`;
    try {
      const tiendas = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen);
      const sel = document.getElementById('rz-codti');
      sel.innerHTML += tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
      sel.onchange = () => { codti = sel.value ? Number(sel.value) : null; };
    } catch {
      contTienda.innerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    }
  } else {
    contTienda.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
  }

  async function cargar() {
    const resumenEl = document.getElementById('rz-resumen');
    const listaEl = document.getElementById('rz-lista');
    resumenEl.innerHTML = '<div class="vacio">Cargando...</div>';
    listaEl.innerHTML = '';
    try {
      const dias = Math.max(1, Number(document.getElementById('rz-dias').value) || 60);
      const qs = new URLSearchParams({ dias: String(dias) });
      if (codti != null) qs.set('codti', String(codti));
      const r = await api('GET', `/api/reportes/equipos-rezagados?${qs.toString()}`);
      resumenEl.innerHTML = `
        <div class="fila">
          <div class="tarjeta" style="text-align:center; margin-bottom:0;"><div class="ayuda">Equipos</div><div style="font-size:18px; font-weight:700;">${r.totalEquipos}</div></div>
          <div class="tarjeta" style="text-align:center; margin-bottom:0;"><div class="ayuda">Valor a costo</div><div style="font-size:18px; font-weight:700;">${formatoDinero(r.valorCostoTotal)}</div></div>
        </div>`;
      if (r.equipos.length === 0) { listaEl.innerHTML = '<div class="vacio">Ningún equipo rezagado con estos criterios.</div>'; return; }
      listaEl.innerHTML = r.equipos.map(eq => `
        <div class="orden-item">
          <div class="orden-cab">
            <span class="orden-folio">${escapar(eq.nombreArticulo)}</span>
            ${eq.marcadoManual ? '<span class="pastilla por-tomar">Marcado a mano</span>' : ''}
          </div>
          <div class="orden-equipo">${escapar(eq.nombreTienda)} · IMEI ${escapar(eq.imei)} · ${escapar(eq.condicion)}</div>
          <div class="orden-meta">
            <span class="orden-fecha">${ic('hourglass')} ${eq.diasEnExistencia} días en existencia</span>
            <span style="font-weight:700;">${formatoDinero(eq.costo)} costo</span>
          </div>
          <div style="margin-top:8px;">
            <button class="btn btn-gris btn-chico rz-toggle" data-codpro="${escapar(eq.codpro)}" data-codti="${eq.codti}" data-marcado="${eq.marcadoManual}">
              ${eq.marcadoManual ? 'Quitar marca manual' : 'Marcar como rezagado'}
            </button>
          </div>
        </div>`).join('');
      listaEl.querySelectorAll('.rz-toggle').forEach(btn => {
        btn.onclick = async () => {
          const codpro = btn.dataset.codpro, codtiBtn = btn.dataset.codti, marcado = btn.dataset.marcado === 'true';
          btn.disabled = true;
          try {
            await api('PATCH', `/api/productos/${encodeURIComponent(codpro)}/rezagado?codti=${codtiBtn}&rezagado=${!marcado}`, undefined);
            cargar();
          } catch (err) {
            alert(err.message || 'No se pudo actualizar.');
            btn.disabled = false;
          }
        };
      });
    } catch (err) {
      resumenEl.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }
  document.getElementById('rz-buscar').onclick = cargar;
  cargar();
}

/** Pestaña "Caja" de Reportes: saldo y movimientos de hoy de todas las sucursales en una sola vista (ROOT/ADMIN). */
async function iniciarCajaConsolidada(cont) {
  cont.innerHTML = `
    <div id="cc-resumen"></div>
    <div id="cc-lista" style="margin-top:10px;"></div>`;

  async function cargar() {
    const resumenEl = document.getElementById('cc-resumen');
    const listaEl = document.getElementById('cc-lista');
    resumenEl.innerHTML = '<div class="vacio">Cargando...</div>';
    listaEl.innerHTML = '';
    try {
      const r = await api('GET', '/api/reportes/caja-consolidada');
      resumenEl.innerHTML = `
        <div class="kp" style="margin-bottom:14px;">
          <div class="kpi"><b class="c1">${ic('banknote')}</b><small>Saldo general</small><strong>${formatoDinero(r.saldoGeneral)}</strong></div>
          <div class="kpi"><b class="c2">${ic('trending-up')}</b><small>Entradas hoy</small><strong>${formatoDinero(r.entradasHoyTotal)}</strong></div>
          <div class="kpi"><b class="c4">${ic('circle-dollar-sign')}</b><small>Salidas hoy</small><strong>${formatoDinero(r.salidasHoyTotal)}</strong></div>
        </div>`;
      listaEl.innerHTML = r.porTienda.length === 0 ? '<div class="vacio">No hay sucursales para mostrar.</div>' : r.porTienda.map(t => `
        <div class="detalle-fila">
          <span class="k">${escapar(t.nombreTienda)} · ${t.numCajas} ${Number(t.numCajas) === 1 ? 'caja' : 'cajas'}</span>
          <span class="v">${formatoDinero(t.saldo)} <span class="ayuda" style="font-weight:400;">(hoy: ${formatoDinero(t.saldoHoy)})</span></span>
        </div>`).join('');
    } catch (err) {
      resumenEl.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }
  cargar();
}

// ── Resultados: estado de resultados, ventas por día y por categoría, accesorios sin movimiento ──

/** Descarga filas como CSV que Excel abre con acentos (UTF-8 con BOM). */
function descargarCSV(nombre, filas) {
  const celda = v => { const t = String(v ?? ''); return /[",\n]/.test(t) ? '"' + t.replace(/"/g, '""') + '"' : t; };
  const texto = '﻿' + filas.map(f => f.map(celda).join(',')).join('\r\n');
  const url = URL.createObjectURL(new Blob([texto], { type: 'text/csv;charset=utf-8' }));
  const a = document.createElement('a');
  a.href = url; a.download = nombre; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** «+12.5 %» / «−3.0 %»; «—» si el periodo anterior no tiene con qué comparar. */
function variacionPct(actual, anterior) {
  const a = Number(actual), b = Number(anterior);
  if (Math.abs(b) < 0.005) return '—';
  const v = 100 * (a - b) / Math.abs(b);
  return (v >= 0 ? '+' : '−') + Math.abs(v).toFixed(1) + ' %';
}
/** Dinero con el signo menos delante del «$»: −$1,234.00. */
function dineroConSigno(n) {
  const v = Number(n || 0);
  return v < -0.004 ? '−' + formatoDinero(-v) : formatoDinero(Math.abs(v) < 0.005 ? 0 : v);
}
function fechaCortaMX(iso) {
  const [y, m, d] = String(iso).split('-').map(Number);
  return new Date(y, m - 1, d).toLocaleDateString('es-MX', { day: '2-digit', month: 'short', year: '2-digit' }).replace(/\./g, '');
}

/** Pestaña «Resultados» de Reportes: lo que el negocio vendió, costó y dejó, con gastos de caja y comparación. */
async function iniciarReporteResultados(cont, s) {
  cont.innerHTML = `
    <div id="rs-tienda"></div>
    <div class="segmentado" id="rs-vistas">
      <button data-v="estado" class="activo">Estado de resultados</button>
      <button data-v="dia">Por día</button>
      <button data-v="categoria">Por categoría</button>
      <button data-v="sinmov">Sin movimiento</button>
    </div>
    <div id="rs-periodo">
      <div class="segmentado" id="rs-presets">
        <button data-p="hoy">Hoy</button>
        <button data-p="ayer">Ayer</button>
        <button data-p="7dias">7 días</button>
        <button data-p="mes" class="activo">Este mes</button>
        <button data-p="mespasado">Mes pasado</button>
        <button data-p="otro">Otras fechas</button>
      </div>
      <div id="rs-fechas" class="fila oculto" style="align-items:flex-end;">
        <div style="flex:1;"><label>Desde</label><input id="rs-desde" type="date"></div>
        <div style="flex:1;"><label>Hasta</label><input id="rs-hasta" type="date"></div>
        <button id="rs-ver" class="btn btn-azul btn-chico">Ver</button>
      </div>
    </div>
    <div id="rs-dias" class="fila oculto" style="align-items:flex-end;">
      <div style="flex:1;"><label>Días sin venderse</label><input id="rs-dias-n" type="number" min="1" value="30"></div>
      <button id="rs-buscar" class="btn btn-azul btn-chico">${ic('search')} Buscar</button>
    </div>
    <div id="rs-cuerpo"></div>`;

  let codti = SUPERIOR.includes(s.rol) ? null : s.codti;
  const contTienda = document.getElementById('rs-tienda');
  if (SUPERIOR.includes(s.rol)) {
    contTienda.innerHTML = `<label class="obligatorio">Sucursal</label><select id="rs-codti"><option value="">Todas las sucursales</option></select>`;
    try {
      const tiendas = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen);
      const sel = document.getElementById('rs-codti');
      sel.innerHTML += tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
      sel.onchange = () => { codti = sel.value ? Number(sel.value) : null; cargar(); };
    } catch {
      contTienda.innerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    }
  } else {
    contTienda.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
  }

  let vista = 'estado', preset = 'mes';
  let exportar = null; // { nombre, filas } de lo que se ve, para el botón de Excel

  function rango() {
    const hoy = new Date();
    const dia = (y, m, d) => new Date(y, m, d);
    switch (preset) {
      case 'hoy': return { desde: fechaISOCorta(hoy), hasta: fechaISOCorta(hoy) };
      case 'ayer': { const a = dia(hoy.getFullYear(), hoy.getMonth(), hoy.getDate() - 1); return { desde: fechaISOCorta(a), hasta: fechaISOCorta(a) }; }
      case '7dias': return { desde: fechaISOCorta(dia(hoy.getFullYear(), hoy.getMonth(), hoy.getDate() - 6)), hasta: fechaISOCorta(hoy) };
      case 'mespasado': return { desde: fechaISOCorta(dia(hoy.getFullYear(), hoy.getMonth() - 1, 1)), hasta: fechaISOCorta(dia(hoy.getFullYear(), hoy.getMonth(), 0)) };
      case 'otro': return { desde: document.getElementById('rs-desde').value, hasta: document.getElementById('rs-hasta').value };
      default: return { desde: fechaISOCorta(dia(hoy.getFullYear(), hoy.getMonth(), 1)), hasta: fechaISOCorta(hoy) };
    }
  }
  function consulta(extra) {
    const qs = new URLSearchParams(extra || {});
    if (codti != null) qs.set('codti', String(codti));
    return qs.toString();
  }
  const botonExcel = () => `<button id="rs-excel" class="btn btn-gris btn-chico" style="margin:8px 0;">${ic('download')} Descargar para Excel</button>`;
  function activarExcel() {
    const b = document.getElementById('rs-excel');
    if (b && exportar) b.onclick = () => descargarCSV(exportar.nombre, exportar.filas);
  }

  async function cargar() {
    const cuerpo = document.getElementById('rs-cuerpo');
    document.getElementById('rs-periodo').classList.toggle('oculto', vista === 'sinmov');
    document.getElementById('rs-dias').classList.toggle('oculto', vista !== 'sinmov');
    document.querySelectorAll('#rs-vistas button').forEach(b => b.classList.toggle('activo', b.dataset.v === vista));
    document.querySelectorAll('#rs-presets button').forEach(b => b.classList.toggle('activo', b.dataset.p === preset));
    document.getElementById('rs-fechas').classList.toggle('oculto', preset !== 'otro');
    exportar = null;
    cuerpo.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      if (vista === 'sinmov') {
        const dias = Math.max(1, Number(document.getElementById('rs-dias-n').value) || 30);
        dibujarSinMovimiento(cuerpo, await api('GET', '/api/reportes/sin-movimiento?' + consulta({ dias: String(dias) })));
      } else {
        const { desde, hasta } = rango();
        if (!desde || !hasta) { cuerpo.innerHTML = '<div class="vacio">Elige las dos fechas.</div>'; return; }
        const q = consulta({ desde, hasta });
        if (vista === 'estado') dibujarEstado(cuerpo, await api('GET', '/api/reportes/estado-resultados?' + q));
        else if (vista === 'dia') dibujarPorDia(cuerpo, await api('GET', '/api/reportes/ventas-por-dia?' + q));
        else dibujarPorCategoria(cuerpo, await api('GET', '/api/reportes/ventas-por-categoria?' + q));
      }
      activarExcel();
    } catch (err) {
      cuerpo.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }

  function dibujarEstado(cuerpo, r) {
    const a = r.actual, b = r.anterior;
    const filas = [], csv = [['Concepto', `${r.desde} a ${r.hasta}`, `${r.anteriorDesde} a ${r.anteriorHasta}`, 'Cambio']];
    const linea = (nombre, va, vb, { clase = '', cambio = true, cantidad = false, pct = false, sangria = false } = {}) => {
      const fmt = v => pct ? Number(v).toFixed(1) + ' %' : cantidad ? String(v) : dineroConSigno(v);
      const cam = cambio ? variacionPct(va, vb) : '';
      const colorCam = cam.startsWith('+') ? 'er-sube' : cam.startsWith('−') ? 'er-baja' : '';
      filas.push(`<tr class="${clase}"><td${sangria ? ' class="er-sangria"' : ''}>${escapar(nombre)}</td><td>${fmt(va)}</td><td class="er-ant">${fmt(vb)}</td><td class="${colorCam}">${cam}</td></tr>`);
      csv.push([nombre.trim(), pct ? Number(va).toFixed(1) : cantidad ? va : Number(va).toFixed(2), pct ? Number(vb).toFixed(1) : cantidad ? vb : Number(vb).toFixed(2), cam]);
    };
    const seccion = t => { filas.push(`<tr class="er-seccion"><td colspan="4">${escapar(t)}</td></tr>`); csv.push([t, '', '', '']); };

    linea('Ventas', a.ventas, b.ventas);
    linea('(−) Devoluciones', -a.devoluciones, -b.devoluciones, { cambio: false });
    linea('Ventas netas', a.ventasNetas, b.ventasNetas, { clase: 'er-sub' });
    linea('(−) Costo de lo vendido', -a.costo, -b.costo, { cambio: false });
    linea('Utilidad bruta', a.utilidadBruta, b.utilidadBruta, { clase: 'er-sub' });
    linea('Margen bruto', a.margenBruto, b.margenBruto, { pct: true, cambio: false, sangria: true });
    // Gastos: los pagados desde caja (por motivo) y los fijos del mes (renta, luz...), de cada uno lo que le toca al periodo
    const gastosTotalA = Number(a.totalGastos) + Number(a.totalGastosFijos || 0), gastosTotalB = Number(b.totalGastos) + Number(b.totalGastosFijos || 0);
    linea('(−) Gastos de operación', -gastosTotalA, -gastosTotalB, { cambio: false });
    const conceptos = [...new Set([...a.gastos.map(g => g.concepto), ...b.gastos.map(g => g.concepto)])];
    conceptos.forEach(c => {
      const va = a.gastos.find(g => g.concepto === c)?.monto || 0, vb = b.gastos.find(g => g.concepto === c)?.monto || 0;
      linea(c, -va, -vb, { cambio: false, sangria: true, clase: 'er-detalle' });
    });
    const fijosA = a.gastosFijos || [], fijosB = b.gastosFijos || [];
    [...new Set([...fijosA.map(g => g.concepto), ...fijosB.map(g => g.concepto)])].forEach(c => {
      const va = fijosA.find(g => g.concepto === c)?.monto || 0, vb = fijosB.find(g => g.concepto === c)?.monto || 0;
      linea(c + ' (fijo)', -va, -vb, { cambio: false, sangria: true, clase: 'er-detalle' });
    });
    linea('Utilidad neta', a.utilidadNeta, b.utilidadNeta, { clase: 'er-total' });
    linea('Margen neto', a.margenNeto, b.margenNeto, { pct: true, cambio: false, sangria: true });
    seccion('Para tu información');
    linea('Número de ventas', a.numVentas, b.numVentas, { cantidad: true });
    linea('Abonos de clientes recibidos', a.abonosRecibidos, b.abonosRecibidos);
    linea('Pagos a proveedores desde caja (compras)', a.pagosProveedor, b.pagosProveedor, { cambio: false });
    linea('Retiros y traslados de caja (no son gasto)', a.retiros, b.retiros, { cambio: false });
    linea('Préstamos a empleados (no son gasto)', a.prestamos, b.prestamos, { cambio: false });

    cuerpo.innerHTML = `
      <div class="kp-h">
        ${kpiH('c1', 'banknote', formatoDinero(a.ventasNetas), 'Ventas netas')}
        ${kpiH('c3', 'trending-up', formatoDinero(a.utilidadBruta), 'Utilidad bruta')}
        ${kpiH(Number(a.utilidadNeta) >= 0 ? 'c3' : 'c6', 'circle-dollar-sign', dineroConSigno(a.utilidadNeta), `Utilidad neta · ${a.margenNeto}%`)}
        ${kpiH('c4', 'receipt', formatoDinero(gastosTotalA), 'Gastos (caja y fijos)')}
      </div>
      <div class="grupo-botones" style="margin:8px 0;">
        ${botonExcel().replace('margin:8px 0;', 'margin:0;')}
        <button id="rs-fijos" class="btn btn-gris btn-chico" style="margin:0;">${ic('receipt')} Gastos fijos</button>
      </div>
      <div class="tarjeta" style="overflow-x:auto;">
        <table class="er-tabla">
          <thead><tr><th>Concepto</th><th>${fechaCortaMX(r.desde)}${r.desde === r.hasta ? '' : ' – ' + fechaCortaMX(r.hasta)}</th><th class="er-ant">Periodo anterior<br><small>${fechaCortaMX(r.anteriorDesde)}${r.anteriorDesde === r.anteriorHasta ? '' : ' – ' + fechaCortaMX(r.anteriorHasta)}</small></th><th>Cambio</th></tr></thead>
          <tbody>${filas.join('')}</tbody>
        </table>
      </div>
      <div class="ayuda">Los gastos son las salidas de caja del periodo (flete, papelería, nómina…), agrupadas por motivo, más los gastos fijos del mes (renta, luz, internet…), de cada uno la parte que le toca al periodo. ${r.incluyeGastosGenerales ? 'Esta vista suma también los gastos generales de la empresa; al elegir una sucursal solo cuentan los suyos. ' : ''}Los retiros del dueño y los traslados no se cuentan como gasto. La utilidad usa el costo con el que se vendió cada artículo. Es una referencia para decidir, no un documento contable.</div>`;
    exportar = { nombre: `estado-de-resultados-${r.desde}_${r.hasta}.csv`, filas: csv };
    const bf = document.getElementById('rs-fijos');
    if (bf) bf.onclick = () => navegar('#/gastos-fijos');
  }

  function dibujarPorDia(cuerpo, r) {
    const max = Math.max(...r.dias.map(d => Number(d.totalVenta)), 1);
    const grafica = r.dias.length <= 31 ? `
      <div class="tarjeta"><div class="barras" role="img" aria-label="Ventas por día">
        ${r.dias.map(d => `
          <div class="barra-col">
            <span class="barra-val">${Number(d.totalVenta) > 0 && r.dias.length <= 14 ? formatoDinero(d.totalVenta).replace('.00', '') : ''}</span>
            <div class="barra-pista"><div class="barra" style="height:${Math.max(Number(d.totalVenta) / max * 100, Number(d.totalVenta) > 0 ? 4 : 1).toFixed(1)}%" title="${escapar(d.dia)}: ${formatoDinero(d.totalVenta)}"></div></div>
            <span class="barra-dia">${Number(d.dia.slice(8, 10))}</span>
          </div>`).join('')}
      </div></div>` : '';
    cuerpo.innerHTML = `
      <div class="kp-h">
        ${kpiH('c1', 'receipt', String(r.numVentas), 'Ventas')}
        ${kpiH('c3', 'banknote', formatoDinero(r.totalVenta), 'Vendido')}
        ${kpiH('c4', 'trending-up', formatoDinero(r.utilidad), 'Utilidad')}
      </div>
      ${botonExcel()}
      ${grafica}
      <div class="tarjeta">${r.dias.filter(d => r.dias.length <= 31 || d.numVentas > 0).reverse().map(d => `
        <div class="detalle-fila"><span class="k">${fechaCortaMX(d.dia)} · ${d.numVentas} ${d.numVentas === 1 ? 'venta' : 'ventas'}</span>
        <span class="v">${formatoDinero(d.totalVenta)} <span class="ayuda" style="font-weight:400;">(utilidad ${formatoDinero(d.utilidad)})</span></span></div>`).join('')}</div>`;
    exportar = { nombre: `ventas-por-dia-${r.desde}_${r.hasta}.csv`, filas: [['Día', 'Ventas', 'Vendido', 'Utilidad'], ...r.dias.map(d => [d.dia, d.numVentas, d.totalVenta, d.utilidad])] };
  }

  function dibujarPorCategoria(cuerpo, r) {
    if (r.categorias.length === 0) { cuerpo.innerHTML = '<div class="tarjeta"><div class="vacio">Sin ventas en este periodo.</div></div>'; return; }
    const max = Math.max(...r.categorias.map(c => Number(c.totalVenta)), 1);
    cuerpo.innerHTML = `
      <div class="kp-h">${kpiH('c3', 'banknote', formatoDinero(r.totalVenta), 'Vendido en el periodo')}</div>
      ${botonExcel()}
      <div class="tarjeta">${r.categorias.map(c => `
        <div class="hbar-fila">
          <div class="hbar-cab"><span>${escapar(c.categoria)} <small class="ayuda">${c.piezas} pza</small></span><strong>${formatoDinero(c.totalVenta)}</strong></div>
          <div class="hbar-pista"><div class="hbar" style="width:${Math.max(Number(c.totalVenta) / max * 100, 1).toFixed(1)}%"></div></div>
          <div class="ayuda">Utilidad ${formatoDinero(c.utilidad)}</div>
        </div>`).join('')}</div>`;
    exportar = { nombre: `ventas-por-categoria-${r.desde}_${r.hasta}.csv`, filas: [['Categoría', 'Piezas', 'Vendido', 'Utilidad'], ...r.categorias.map(c => [c.categoria, c.piezas, c.totalVenta, c.utilidad])] };
  }

  function dibujarSinMovimiento(cuerpo, r) {
    cuerpo.innerHTML = `
      <div class="kp-h">
        ${kpiH('c1', 'package', String(r.totalArticulos), 'Accesorios y refacciones sin venderse')}
        ${kpiH('c4', 'banknote', formatoDinero(r.valorParado), 'Dinero parado (a costo)')}
      </div>
      ${r.articulos.length === 0 ? '' : botonExcel()}
      ${r.limitado ? '<div class="mensaje info">Se muestran los 300 que más dinero tienen parado.</div>' : ''}
      <div class="tarjeta">${r.articulos.length === 0 ? `<div class="vacio">Todo lo que tienes se ha vendido en los últimos ${r.dias} días.</div>` : r.articulos.map(a => `
        <div class="detalle-fila"><span class="k">${escapar(a.nombreProducto)}<br><small>${escapar(a.nombreTienda)} · ${Number(a.stock)} pza · ${a.ultimaVenta ? 'última venta ' + formatoFecha(a.ultimaVenta) : 'sin ventas registradas'}</small></span>
        <span class="v">${formatoDinero(a.valorCosto)}</span></div>`).join('')}</div>`;
    exportar = { nombre: `sin-movimiento-${r.dias}-dias.csv`, filas: [['Código', 'Producto', 'Sucursal', 'Existencia', 'Valor a costo', 'Última venta'], ...r.articulos.map(a => [a.codpro, a.nombreProducto, a.nombreTienda, a.stock, a.valorCosto, a.ultimaVenta || ''])] };
  }

  document.querySelectorAll('#rs-vistas button').forEach(b => b.onclick = () => { vista = b.dataset.v; cargar(); });
  document.querySelectorAll('#rs-presets button').forEach(b => b.onclick = () => {
    preset = b.dataset.p;
    if (preset === 'otro') {
      if (!document.getElementById('rs-desde').value) {
        document.getElementById('rs-desde').value = fechaISOCorta(new Date(new Date().getFullYear(), new Date().getMonth(), 1));
        document.getElementById('rs-hasta').value = fechaISOCorta(new Date());
      }
      document.querySelectorAll('#rs-presets button').forEach(x => x.classList.toggle('activo', x === b));
      document.getElementById('rs-fechas').classList.remove('oculto');
      return;
    }
    cargar();
  });
  document.getElementById('rs-ver').onclick = cargar;
  document.getElementById('rs-buscar').onclick = cargar;
  cargar();
}

// ── Ayuda: el manual de usuario dentro de la app ────────────────────────────────────────────
// El texto vive en /app/ayuda/manual.md (Markdown sencillo: # título, ## tema, ### subtítulo, listas, > notas, tablas).

let MANUAL = null;

function quitarAcentos(t) { return String(t).normalize('NFD').replace(/[̀-ͯ]/g, ''); }
function slugTema(t) { return quitarAcentos(t).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, ''); }

/** **negrita** y `código` dentro de una línea de texto, con el resto escapado. */
function textoManualHtml(t) {
  return escapar(t).replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>').replace(/`(.+?)`/g, '<code>$1</code>');
}

function parsearManual(md) {
  const temas = [];
  let titulo = 'Manual de usuario', actual = null, parrafo = [], lista = [], numerada = false, nota = [], tabla = [];
  const cerrarParrafo = () => { if (parrafo.length) { actual?.bloques.push({ t: 'p', x: parrafo.join(' ') }); parrafo = []; } };
  const cerrarLista = () => { if (lista.length) { actual?.bloques.push({ t: 'l', n: numerada, x: lista }); lista = []; } };
  const cerrarNota = () => { if (nota.length) { actual?.bloques.push({ t: 'n', x: nota.join(' ') }); nota = []; } };
  const celdas = f => f.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map(c => c.trim());
  const cerrarTabla = () => {
    if (!tabla.length) return;
    const filas = tabla.map(celdas).filter(c => !c.every(x => /^:?-{2,}:?$/.test(x)));
    if (filas.length) actual?.bloques.push({ t: 't', cab: filas[0], filas: filas.slice(1) });
    tabla = [];
  };
  for (const cruda of md.replace(/\r\n/g, '\n').split('\n')) {
    const linea = cruda.replace(/\s+$/, '');
    const esLista = linea.startsWith('- '), num = /^\d+\.\s+(.*)$/.exec(linea), esNota = linea.startsWith('>'), esTabla = linea.startsWith('|');
    if (!esLista && !num) cerrarLista();
    if (!esNota) cerrarNota();
    if (!esTabla) cerrarTabla();
    const esImg = /^!\[(.*)\]\((.+)\)$/.exec(linea);
    const sigue = linea !== '' && !esLista && !num && !esNota && !esTabla && !esImg && !linea.startsWith('#');
    if (!sigue) cerrarParrafo();
    if (esImg) actual?.bloques.push({ t: 'i', x: esImg[1], src: esImg[2] });
    else if (linea.startsWith('### ')) actual?.bloques.push({ t: 'h3', x: linea.slice(4).trim() });
    else if (linea.startsWith('## ')) { actual = { titulo: linea.slice(3).trim(), bloques: [] }; actual.slug = slugTema(actual.titulo); temas.push(actual); }
    else if (linea.startsWith('# ')) titulo = linea.slice(2).trim();
    else if (esLista) { if (lista.length && numerada) cerrarLista(); numerada = false; lista.push(linea.slice(2).trim()); }
    else if (num) { if (lista.length && !numerada) cerrarLista(); numerada = true; lista.push(num[1].trim()); }
    else if (esNota) nota.push(linea.slice(1).trim());
    else if (esTabla) tabla.push(linea);
    else if (sigue) parrafo.push(linea.trim());
  }
  cerrarParrafo(); cerrarLista(); cerrarNota(); cerrarTabla();
  for (const t of temas) {
    t.texto = quitarAcentos(t.titulo + ' ' + t.bloques.map(b => b.x ? (Array.isArray(b.x) ? b.x.join(' ') : b.x) : [...b.cab, ...b.filas.flat()].join(' ')).join(' '))
      .toLowerCase().replace(/\*\*|`/g, '');
  }
  return { titulo, temas };
}

function temaHtml(t) {
  return `<h2>${escapar(t.titulo)}</h2>` + t.bloques.map(b => {
    if (b.t === 'h3') return `<h3>${textoManualHtml(b.x)}</h3>`;
    if (b.t === 'p') return `<p>${textoManualHtml(b.x)}</p>`;
    if (b.t === 'i') return `<figure class="man-fig"><img src="/app/ayuda/${escapar(b.src)}" alt="${escapar(b.x)}" loading="lazy"><figcaption>${escapar(b.x)}</figcaption></figure>`;
    if (b.t === 'n') return `<blockquote>${textoManualHtml(b.x)}</blockquote>`;
    if (b.t === 'l') { const e = b.n ? 'ol' : 'ul'; return `<${e}>${b.x.map(i => `<li>${textoManualHtml(i)}</li>`).join('')}</${e}>`; }
    return `<div class="man-tabla"><table><thead><tr>${b.cab.map(c => `<th>${textoManualHtml(c)}</th>`).join('')}</tr></thead><tbody>${
      b.filas.map(f => `<tr>${f.map(c => `<td>${textoManualHtml(c)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
  }).join('');
}

async function cargarManual() {
  if (MANUAL) return MANUAL;
  const r = await fetch('/app/ayuda/manual.md');
  if (!r.ok) throw new Error('No se pudo cargar el manual (sin conexión y sin copia guardada).');
  MANUAL = parsearManual(await r.text());
  return MANUAL;
}

/** El tema del manual que corresponde a la pantalla (la ruta) donde está la persona; F1 y el botón «?» lo usan. */
function temaDeRuta(ruta) {
  const mapa = {
    pos: 'Punto de Venta', equipos: 'Equipos', servicios: 'Corte de Servicios', permisos: 'Roles y permisos', caja: 'Caja', corte: 'Caja', devoluciones: 'Devoluciones', devolucion: 'Devoluciones',
    inventario: 'Inventario', producto: 'Inventario', 'editar-articulos': 'Inventario', 'ajuste-existencias': 'Inventario', precios: 'Inventario', catalogos: 'Inventario', auditoria: 'Inventario',
    'inventario-fisico': 'Inventario físico', mermas: 'Control de mermas', rastreo: 'Rastreo de equipos', tareas: 'Tareas', traspasos: 'Traspasos', traspaso: 'Traspasos', 'traspaso-nuevo': 'Traspasos', faltantes: 'Traspasos',
    clientes: 'Clientes', cliente: 'Clientes', cxc: 'Cuentas por Cobrar', cuenta: 'Cuentas por Cobrar',
    garantias: 'Garantías', garantia: 'Garantías',
    recepcion: 'Órdenes de Servicio', taller: 'Órdenes de Servicio', consultar: 'Órdenes de Servicio', orden: 'Órdenes de Servicio',
    pendientes: 'Trabajar sin conexión',
    compras: 'Compras y Proveedores', compra: 'Compras y Proveedores', 'compra-nueva': 'Compras y Proveedores',
    descuentos: 'Descuentos', reportes: 'Reportes',
    empleados: 'Empleados, nómina y comisiones', empleado: 'Empleados, nómina y comisiones', nomina: 'Empleados, nómina y comisiones',
    'nomina-detalle': 'Empleados, nómina y comisiones', 'nomina-historial': 'Empleados, nómina y comisiones',
    descansos: 'Empleados, nómina y comisiones', comisiones: 'Empleados, nómina y comisiones',
  };
  return mapa[ruta] || 'Primeros pasos';
}

function abrirAyudaDeAquiMismo() {
  const ruta = (location.hash || '').split('/')[1] || 'menu';
  if (ruta === 'ayuda' || ruta === 'login') return;
  navegar('#/ayuda/' + slugTema(temaDeRuta(ruta)));
}
document.getElementById('btn-ayuda').onclick = abrirAyudaDeAquiMismo;
// Un lector con el teclado en otro idioma manda el guion como apóstrofo: MIC'000002 se corrige a MIC-000002 en cualquier campo de texto
document.addEventListener('input', e => {
  const t = e.target;
  if (!t || t.tagName !== 'INPUT' || !/^(text|search|)$/.test(t.type || '')) return;
  const v = t.value;
  if (/(^|\s)[A-Z]{2,4}['´’]/.test(v)) t.value = v.replace(/(^|\s)([A-Z]{2,4})['´’]/g, '$1$2-');
});
document.addEventListener('keydown', e => {
  if (e.key === 'F1') { e.preventDefault(); abrirAyudaDeAquiMismo(); }
});

async function pantallaAyuda(param) {
  root.innerHTML = `
    ${cabeceraPantalla(ic('circle-help') + ' Ayuda', 'Manual de usuario: cómo usar cada parte del sistema', `<button id="ay-imprimir" class="btn btn-gris">${ic('printer')} Imprimir o guardar PDF</button>`)}
    <div id="ay-cuerpo"><div class="vacio">Cargando...</div></div>`;
  let manual;
  try { manual = await cargarManual(); }
  catch (err) {
    document.getElementById('ay-cuerpo').innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.message)}</div></div>`;
    return;
  }
  document.getElementById('ay-cuerpo').innerHTML = `
    <input id="ay-buscar" type="search" placeholder="Buscar en el manual (por ejemplo: corte, IMEI, devolución)" autocomplete="off">
    <div class="ayuda-marco">
      <nav id="ay-indice" class="ayuda-indice"></nav>
      <article id="ay-tema" class="ayuda-tema tarjeta"></article>
    </div>`;
  let actual = manual.temas.find(t => t.slug === param) || manual.temas[0];

  function pintarIndice() {
    const q = quitarAcentos(document.getElementById('ay-buscar').value.trim()).toLowerCase();
    const lista = q ? manual.temas.filter(t => t.texto.includes(q)) : manual.temas;
    const nav = document.getElementById('ay-indice');
    nav.innerHTML = lista.length ? lista.map(t => `<button data-s="${t.slug}" class="${t.slug === actual.slug ? 'activo' : ''}">${escapar(t.titulo)}</button>`).join('')
      : '<div class="ayuda">Ningún tema menciona eso.</div>';
    nav.querySelectorAll('button').forEach(b => b.onclick = () => { actual = manual.temas.find(t => t.slug === b.dataset.s); pintarTema(); pintarIndice(); });
    if (q && lista.length && !lista.includes(actual)) { actual = lista[0]; pintarTema(); pintarIndice(); }
  }
  function pintarTema() {
    const el = document.getElementById('ay-tema');
    el.innerHTML = temaHtml(actual);
    // Tocar una captura la muestra grande
    el.querySelectorAll('.man-fig img').forEach(im => im.onclick = () => {
      const v = document.createElement('div');
      v.className = 'man-visor';
      v.innerHTML = `<img src="${im.src}" alt="${escapar(im.alt)}">`;
      v.onclick = () => v.remove();
      document.body.appendChild(v);
    });
    el.scrollTop = 0;
    if (history.replaceState) history.replaceState(null, '', '#/ayuda/' + actual.slug);
    window.scrollTo(0, 0);
  }
  document.getElementById('ay-buscar').oninput = pintarIndice;
  pintarIndice();
  pintarTema();

  document.getElementById('ay-imprimir').onclick = () => {
    const div = document.createElement('div');
    div.id = 'ay-impresion';
    div.innerHTML = `<h1>${escapar(manual.titulo)}</h1>` + manual.temas.map(t => `<section>${temaHtml(t)}</section>`).join('');
    document.body.appendChild(div);
    document.body.classList.add('imprimiendo-manual');
    window.print();
    document.body.classList.remove('imprimiendo-manual');
    div.remove();
  };
}

// El inventario físico (contar, revisar y confirmar) vive en js/inventariofisico.js.

// ── Nómina ───────────────────────────────────────────────────────────────

/** Sugiere el período quincenal según la fecha de hoy: 1–15 (paga el 16) o 16–fin de mes (paga el 1). */
function sugerirPeriodoNomina() {
  const hoy = new Date();
  let inicio, fin, pago;
  if (hoy.getDate() <= 15) {
    inicio = new Date(hoy.getFullYear(), hoy.getMonth(), 1);
    fin = new Date(hoy.getFullYear(), hoy.getMonth(), 15);
    pago = new Date(hoy.getFullYear(), hoy.getMonth(), 16);
  } else {
    inicio = new Date(hoy.getFullYear(), hoy.getMonth(), 16);
    fin = new Date(hoy.getFullYear(), hoy.getMonth() + 1, 0);
    pago = new Date(hoy.getFullYear(), hoy.getMonth() + 1, 1);
  }
  return { inicio: fechaISOCorta(inicio), fin: fechaISOCorta(fin), pago: fechaISOCorta(pago) };
}

async function pantallaNomina() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('NOMINA')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar la nómina.</div>'; return; }
  root.innerHTML = `${cabeceraPantalla(ic('banknote') + ' Nómina', 'Períodos, percepciones y pagos del personal')}<div id="nm-cuerpo"><div class="vacio">Cargando...</div></div>`;
  cargarNomina();
}

async function cargarNomina() {
  const cont = document.getElementById('nm-cuerpo');
  cont.innerHTML = '<div class="vacio">Cargando...</div>';
  try {
    const p = await api('GET', '/api/nomina/periodos/activo');
    if (!p.activo) {
      cont.innerHTML = `
        <div class="tarjeta" style="text-align:center;">
          <p class="ayuda">No hay ningún período de nómina abierto.</p>
          <div id="nm-fechas" style="text-align:left;"></div>
          <button id="nm-abrir" class="btn btn-verde" style="margin-top:10px;">${ic('plus')} Abrir período</button>
          <button id="nm-historial" class="btn btn-gris" style="margin-top:8px;">${ic('history')} Ver períodos anteriores</button>
        </div>`;
      const { inicio, fin, pago } = sugerirPeriodoNomina();
      document.getElementById('nm-fechas').innerHTML = `
        <label>Desde</label><input type="date" id="nm-desde" value="${inicio}">
        <label>Hasta</label><input type="date" id="nm-hasta" value="${fin}">
        <label>Fecha de pago</label><input type="date" id="nm-pago" value="${pago}">`;
      document.getElementById('nm-abrir').onclick = async () => {
        const fechaInicio = document.getElementById('nm-desde').value;
        const fechaFin = document.getElementById('nm-hasta').value;
        const fechaPago = document.getElementById('nm-pago').value;
        if (!fechaInicio || !fechaFin || !fechaPago) return alert('Completa las tres fechas.');
        try {
          await api('POST', `/api/nomina/periodos?fechaInicio=${fechaInicio}&fechaFin=${fechaFin}&fechaPago=${fechaPago}`, undefined);
          cargarNomina();
        } catch (err) { alert(err.message || 'No se pudo abrir el período.'); }
      };
      document.getElementById('nm-historial').onclick = () => { location.hash = '#/nomina-historial'; };
      return;
    }
    dibujarPeriodoActivo(cont, p);
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function dibujarPeriodoActivo(cont, p) {
  cont.innerHTML = `
    <div class="tarjeta">
      <div class="ayuda">Período #${p.idperiodo} · ${p.fechaInicio} al ${p.fechaFin} · paga el ${p.fechaPago}</div>
      <div class="fila" style="margin-top:8px;">
        <div class="tarjeta" style="text-align:center; margin-bottom:0;"><div class="ayuda">Empleados</div><div style="font-size:18px; font-weight:700;">${p.totalEmpleados}</div></div>
        <div class="tarjeta" style="text-align:center; margin-bottom:0;"><div class="ayuda">Pendientes</div><div style="font-size:18px; font-weight:700;">${p.totalPendientes}</div></div>
        <div class="tarjeta" style="text-align:center; margin-bottom:0;"><div class="ayuda">Total neto</div><div style="font-size:18px; font-weight:700;">${formatoDinero(p.totalNeto)}</div></div>
      </div>
      <button id="nm-cerrar" class="btn btn-ambar" style="margin-top:10px;" ${Number(p.totalPendientes) > 0 ? 'disabled' : ''}>${ic('circle-check')} Cerrar período</button>
      <button id="nm-faltantes" class="btn btn-gris" style="margin-top:8px;">${ic('refresh-cw')} Traer faltantes de caja</button>
      <button class="btn btn-gris" style="margin-top:8px;" onclick="navegar('#/nomina-historial')">${ic('history')} Ver períodos anteriores</button>
      <div class="ayuda" style="margin-top:6px;">Los faltantes de los cortes de caja se descuentan solos (a quien cerró el turno) al abrir el período y al pagar.</div>
    </div>
    <div id="nm-lista" style="margin-top:10px;"><div class="vacio">Cargando...</div></div>`;

  document.getElementById('nm-cerrar').onclick = async () => {
    if (!confirm('¿Cerrar este período de nómina? Ya no se podrá modificar.')) return;
    try { await api('POST', `/api/nomina/periodos/${p.idperiodo}/cerrar`, undefined); cargarNomina(); }
    catch (err) { alert(err.message || 'No se pudo cerrar.'); }
  };

  document.getElementById('nm-faltantes').onclick = async () => {
    try {
      const r = await api('POST', `/api/nomina/periodos/${p.idperiodo}/faltantes`, undefined);
      alert(r.descontados ? `${r.descontados} faltante(s) de caja se agregaron como deducción.` : 'No hay faltantes nuevos por descontar.');
      cargarNomina();
    } catch (err) { alert(err.message || 'No se pudieron traer los faltantes.'); }
  };

  const listaEl = document.getElementById('nm-lista');
  try {
    const r = await api('GET', `/api/nomina/periodos/${p.idperiodo}/detalles`);
    listaEl.innerHTML = r.detalles.map(d => `
      <div class="orden-item nm-fila" style="cursor:pointer;" data-id="${d.iddetalle}">
        <div class="orden-cab">
          <span class="orden-folio">${escapar(d.nombreEmpleado)}</span>
          <span class="pastilla ${d.estado === 1 ? 'lista' : 'pendiente'}">${escapar(d.estadoDisplay)}</span>
        </div>
        <div class="orden-equipo">${escapar(d.nombreTienda || '—')}</div>
        <div class="orden-meta">
          <span class="orden-fecha">Percepciones ${formatoDinero(d.totalPercepciones)} · Deducciones ${formatoDinero(d.totalDeducciones)}</span>
          <span style="font-weight:700;">${formatoDinero(d.totalNeto)}</span>
        </div>
      </div>`).join('');
    listaEl.querySelectorAll('.nm-fila').forEach(el => {
      el.onclick = () => { location.hash = '#/nomina-detalle/' + el.dataset.id; };
    });
  } catch (err) {
    listaEl.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function pantallaNominaHistorial() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('NOMINA')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar la nómina.</div>'; return; }
  root.innerHTML = `${cabeceraPantalla(ic('history') + ' Historial de nómina', 'Períodos de pago anteriores')}<div id="nmh-lista"><div class="vacio">Cargando...</div></div>`;
  const listaEl = document.getElementById('nmh-lista');
  try {
    const lista = await api('GET', '/api/nomina/periodos');
    listaEl.innerHTML = lista.length === 0 ? '<div class="vacio">Sin períodos registrados.</div>' : lista.map(p => `
      <div class="orden-item">
        <div class="orden-cab">
          <span class="orden-folio">Período #${p.idperiodo}</span>
          <span class="pastilla ${p.estado === 1 ? 'lista' : 'pendiente'}">${escapar(p.estadoDisplay)}</span>
        </div>
        <div class="orden-equipo">${p.fechaInicio} al ${p.fechaFin} · paga ${p.fechaPago}</div>
        <div class="orden-meta">
          <span class="orden-fecha">${p.totalEmpleados} empleado(s)</span>
          <span style="font-weight:700;">${formatoDinero(p.totalNeto)}</span>
        </div>
      </div>`).join('');
  } catch (err) {
    listaEl.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function pantallaNominaDetalle(iddetalle) {
  const s = Sesion.obtener();
  if (!Sesion.tiene('NOMINA')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar la nómina.</div>'; return; }
  root.innerHTML = `${cabeceraPantalla(ic('banknote') + ' Línea de nómina', 'Percepciones, deducciones y pago de un empleado')}<div id="nmd-cuerpo"><div class="vacio">Cargando...</div></div>`;
  cargarNominaDetalle(iddetalle, s);
}

async function cargarNominaDetalle(iddetalle, s) {
  const cont = document.getElementById('nmd-cuerpo');
  cont.innerHTML = '<div class="vacio">Cargando...</div>';
  try {
    const d = await api('GET', `/api/nomina/detalles/${iddetalle}`);
    const editable = d.estado === 0;
    cont.innerHTML = `
      <div class="tarjeta">
        <h2 style="margin-top:0;">${escapar(d.nombreEmpleado)}</h2>
        <div class="ayuda">${escapar(d.nombreTienda || '—')}</div>
        <span class="pastilla ${editable ? 'pendiente' : 'lista'}">${escapar(d.estadoDisplay)}</span>
      </div>
      <div class="tarjeta">
        <h2 style="margin-top:0;">Percepciones</h2>
        <div id="nmd-percepciones"></div>
        ${editable ? `
        <div class="fila" style="margin-top:8px;">
          <input id="nmd-p-concepto" placeholder="Concepto (ej. Bono)">
          <input id="nmd-p-monto" type="number" step="0.01" placeholder="Monto">
        </div>
        <button id="nmd-p-agregar" class="btn btn-verde btn-chico" style="margin-top:6px;">+ Agregar percepción</button>` : ''}
      </div>
      <div class="tarjeta">
        <h2 style="margin-top:0;">Deducciones</h2>
        <div id="nmd-deducciones"></div>
        ${editable ? `
        <div class="fila" style="margin-top:8px;">
          <input id="nmd-d-concepto" placeholder="Concepto (ej. Falta)">
          <input id="nmd-d-monto" type="number" step="0.01" placeholder="Monto">
        </div>
        <button id="nmd-d-agregar" class="btn btn-gris btn-chico" style="margin-top:6px;">+ Agregar deducción</button>` : ''}
      </div>
      <div class="tarjeta" style="text-align:center;">
        <div class="ayuda">Neto a pagar</div>
        <div style="font-size:22px; font-weight:700;">${formatoDinero(d.totalNeto)}</div>
        ${editable ? '<div id="nmd-pagar-form" style="margin-top:10px; text-align:left;"></div>'
          : `<div class="ayuda" style="margin-top:6px;">Pagado desde ${escapar(d.nombreCaja || '—')} · ${formatoFecha(d.fechaPago)}</div>`}
      </div>`;

    const dibujarLineas = (contId, items, tipo) => {
      const el = document.getElementById(contId);
      el.innerHTML = items.length === 0 ? '<div class="vacio">Sin líneas.</div>' : items.map(it => `
        <div class="detalle-fila">
          <span class="k">${escapar(it.concepto)}${it.idprestamo ? ' <span class="ayuda">(abono a préstamo)</span>' : ''}${it.idsesionCaja ? ' <span class="ayuda">(del corte de caja; si lo quitas se perdona)</span>' : ''}</span>
          <span class="v">${formatoDinero(it.monto)}${editable ? ` <button class="btn-icono nmd-del" data-tipo="${tipo}" data-id="${tipo === 'percepcion' ? it.idpercepcion : it.iddeduccion}">${ic('x')}</button>` : ''}</span>
        </div>`).join('');
    };
    dibujarLineas('nmd-percepciones', d.percepciones, 'percepcion');
    dibujarLineas('nmd-deducciones', d.deducciones, 'deduccion');

    document.querySelectorAll('.nmd-del').forEach(btn => {
      btn.onclick = async () => {
        try {
          if (btn.dataset.tipo === 'percepcion') await api('DELETE', `/api/nomina/percepciones/${btn.dataset.id}`, undefined);
          else await api('DELETE', `/api/nomina/deducciones/${btn.dataset.id}`, undefined);
          cargarNominaDetalle(iddetalle, s);
        } catch (err) { alert(err.message || 'No se pudo quitar.'); }
      };
    });

    if (!editable) return;

    document.getElementById('nmd-p-agregar').onclick = async () => {
      const concepto = document.getElementById('nmd-p-concepto').value.trim();
      const monto = document.getElementById('nmd-p-monto').value;
      if (!concepto || !monto) return;
      try {
        await api('POST', `/api/nomina/detalles/${iddetalle}/percepciones?concepto=${encodeURIComponent(concepto)}&monto=${monto}`, undefined);
        cargarNominaDetalle(iddetalle, s);
      } catch (err) { alert(err.message || 'No se pudo agregar.'); }
    };
    document.getElementById('nmd-d-agregar').onclick = async () => {
      const concepto = document.getElementById('nmd-d-concepto').value.trim();
      const monto = document.getElementById('nmd-d-monto').value;
      if (!concepto || !monto) return;
      try {
        await api('POST', `/api/nomina/detalles/${iddetalle}/deducciones?concepto=${encodeURIComponent(concepto)}&monto=${monto}`, undefined);
        cargarNominaDetalle(iddetalle, s);
      } catch (err) { alert(err.message || 'No se pudo agregar.'); }
    };

    const cajaForm = document.getElementById('nmd-pagar-form');
    cajaForm.innerHTML = `<div id="nmd-tienda"></div><div id="nmd-caja" style="margin-top:6px;"></div><button id="nmd-pagar" class="btn btn-verde btn-dinero" style="margin-top:8px;">${ic('banknote')} Pagar</button>`;
    let idCajaElegida = null;
    const cargarCajas = async (codti) => {
      const cajas = await api('GET', `/api/cajas/tienda/${codti}`);
      const cajaSel = document.getElementById('nmd-caja');
      if (cajas.length === 0) { cajaSel.innerHTML = '<div class="mensaje info">Esta sucursal no tiene caja.</div>'; idCajaElegida = null; return; }
      cajaSel.innerHTML = `<select id="nmd-idcaja">${cajas.map(c => `<option value="${c.idCaja}">${escapar(c.nombreCaja)}</option>`).join('')}</select>`;
      idCajaElegida = cajas.find(c => c.esCajaPrincipal)?.idCaja ?? cajas[0].idCaja;
      document.getElementById('nmd-idcaja').value = idCajaElegida;
      document.getElementById('nmd-idcaja').onchange = (e) => { idCajaElegida = Number(e.target.value); };
    };
    const codtiInicial = await dibujarSelectorSucursal(document.getElementById('nmd-tienda'), s, (c) => cargarCajas(c));
    // Por defecto, Bodega/Matriz si aparece en la lista — normalmente de ahí sale el pago de nómina.
    const selTienda = document.getElementById('nmd-tienda').querySelector('select');
    if (selTienda) {
      const bodega = Array.from(selTienda.options).find(o => /bodega|matriz/i.test(o.textContent));
      if (bodega) { selTienda.value = bodega.value; await cargarCajas(Number(bodega.value)); }
      else if (codtiInicial != null) await cargarCajas(codtiInicial);
    } else if (codtiInicial != null) {
      await cargarCajas(codtiInicial);
    }

    document.getElementById('nmd-pagar').onclick = async () => {
      if (idCajaElegida == null) return alert('Selecciona una caja.');
      if (!confirm(`¿Pagar ${formatoDinero(d.totalNeto)} a ${d.nombreEmpleado}?`)) return;
      try {
        await api('POST', `/api/nomina/detalles/${iddetalle}/pagar?idCaja=${idCajaElegida}`, undefined);
        cargarNominaDetalle(iddetalle, s);
      } catch (err) { alert(err.message || 'No se pudo pagar.'); }
    };
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

// ── Inventario ───────────────────────────────────────────────────────────

const TIPO_ICONO = { CELULAR: ic('smartphone'), TABLET: ic('smartphone'), ACCESORIO: ic('headphones'), REFACCION: ic('wrench'), SERVICIO: ic('receipt') };

async function pantallaInventario() {
  const s = Sesion.obtener();
  bajoStockCache.expira = 0; // se refresca el badge del menú la próxima vez que se dibuje, por si aquí cambia el stock
  const verCosto = Sesion.tiene('COSTOS_VER');
  root.innerHTML = `
    ${cabeceraPantalla(ic('package') + ' Inventario', 'Control de productos y stock',
      `<button id="iv-equipos" class="btn btn-gris">${ic('smartphone')} Equipos (IMEI)</button>` + (Sesion.tiene('CATALOGOS_EDITAR') ? `<button id="iv-catalogos" class="btn btn-gris">${ic('tags')} Catálogos</button>` : '')
      + (Sesion.tiene('INVENTARIO_EDITAR') ? `<button id="iv-nuevo" class="btn btn-azul">${ic('plus')} Nuevo producto</button>` : ''))}
    ${Sesion.tiene('INVENTARIO_EDITAR') ? '<div id="iv-form" class="oculto"></div>' : ''}
    <div class="kp-h" id="iv-kpis">
      ${kpiH('c1', 'package', '…', 'Total de productos', 'iv-k-total')}
      ${verCosto ? kpiH('c3', 'banknote', '…', 'Valor del inventario (al costo)', 'iv-k-valor') : ''}
      ${kpiH('c4', 'triangle-alert', '…', 'Con stock bajo', 'iv-k-bajo')}
    </div>
    <div class="tarjeta iv-filtros">
      <div id="iv-tienda"></div>
      <div class="iv-filtros-fila">
        <div class="buscador buscar-ic">${ic('search')}<input id="iv-buscar" placeholder="Nombre, código, marca o modelo"></div>
        <select id="iv-cat" aria-label="Categoría"><option value="">Todas las categorías</option></select>
        <label class="casilla-chica"><input type="checkbox" id="iv-bajo-stock"> Solo bajo stock</label>
        <label class="casilla-chica" title="Busca el artículo en las demás sucursales para pedirlo en un traspaso"><input type="checkbox" id="iv-todas"> En todas las tiendas</label>
        <select id="iv-tipo" aria-label="Tipo de artículo" style="display:none;"><option value="">Accesorios y equipos</option><option value="acc">Solo accesorios</option><option value="ref">Solo refacciones</option><option value="eq">Solo equipos</option></select>
      </div>
      <div id="iv-conteo" class="ayuda" style="margin-top:8px;"></div>
      <div id="iv-lista" style="margin-top:6px;"><div class="vacio">Cargando...</div></div>
    </div>`;

  let codti = s.codti;
  let productosInv = [];
  // Con «En todas las tiendas» se busca el artículo en las demás sucursales para pedirlo en un traspaso
  let busquedaTiendas = 0, pausaTiendas = null, existencias = [];
  const buscarEnTiendas = () => {
    const q = document.getElementById('iv-buscar').value.trim();
    const cont = document.getElementById('iv-lista');
    const conteo = document.getElementById('iv-conteo');
    const esta = ++busquedaTiendas;
    clearTimeout(pausaTiendas);
    if (q.length < 2) { conteo.textContent = ''; cont.innerHTML = '<div class="vacio">Escribe al menos 2 letras del nombre, código o IMEI para ver dónde hay.</div>'; return; }
    conteo.textContent = 'Buscando en las demás tiendas...';
    pausaTiendas = setTimeout(async () => {
      try {
        const r = await api('GET', `/api/productos/existencias?texto=${encodeURIComponent(q)}&excluir=${codti ?? ''}`);
        if (esta !== busquedaTiendas) return;
        const tipo = document.getElementById('iv-tipo').value;   // solo accesorios o solo equipos
        existencias = r.filter(x => tipo === 'eq' ? x.esEquipo : tipo === 'ref' ? x.tipo === 'REFACCION' : tipo === 'acc' ? !x.esEquipo && x.tipo !== 'REFACCION' : true);
        const que = tipo === 'eq' ? 'equipos' : tipo === 'ref' ? 'refacciones' : tipo === 'acc' ? 'accesorios' : 'existencia';
        conteo.textContent = existencias.length === 0 ? `Sin ${que} en las demás tiendas` : `${new Set(existencias.map(x => x.nombre)).size} artículos en ${new Set(existencias.map(x => x.codti)).size} tiendas`;
        const puedePedir = Sesion.tiene('TRASPASOS');
        cont.innerHTML = existencias.length === 0 ? `<div class="vacio">Ninguna otra tienda tiene ${tipo ? que + ' que coincidan con' : 'existencia de'} «${escapar(q)}».</div>` : existencias.map((x, i) => `
          <div class="orden-item">
            <div class="orden-cab"><span class="orden-folio">${escapar(x.nombre)}</span><span style="font-weight:700;">${Number(x.existencia)}</span></div>
            <div class="orden-cliente">${escapar(x.tienda)}${x.esAlmacen ? ' (bodega)' : ''} · ${x.esEquipo ? 'Equipo (IMEI)' : escapar(x.codpro)}${x.precio != null ? ' · ' + formatoDinero(x.precio) : ''}</div>
            <div class="grupo-botones" style="margin-top:6px;">
              ${x.esEquipo ? `<button class="btn btn-gris btn-chico iv-imei" data-i="${i}">${ic('smartphone')} Ver IMEI</button>`
                : x.codpro ? `<button class="btn btn-gris btn-chico iv-copiar" data-i="${i}">${ic('clipboard-check')} Copiar código</button>` : ''}
              ${puedePedir ? `<button class="btn btn-azul btn-chico iv-pedir" data-i="${i}">${ic('arrow-left-right')} ${x.esEquipo ? 'Elegir equipos en la solicitud' : 'Pedir traspaso'}</button>` : ''}
            </div>
            <div class="iv-unidades"></div>
          </div>`).join('');
        cont.querySelectorAll('.iv-copiar').forEach(b => b.onclick = () => copiarTexto(existencias[Number(b.dataset.i)].codpro, 'Código'));
        cont.querySelectorAll('.iv-imei').forEach(b => b.onclick = () => verImeisDeTienda(existencias[Number(b.dataset.i)], b.closest('.orden-item').querySelector('.iv-unidades'), q));
        cont.querySelectorAll('.iv-pedir').forEach(b => b.onclick = async () => {
          const x = existencias[Number(b.dataset.i)];
          // un equipo se pide por IMEI o serie: se elige en el formulario de la solicitud
          if (x.esEquipo) { navegar('#/traspaso-nuevo/solicitud'); return; }
          const texto = prompt(`¿Cuántas piezas le pides a ${x.tienda}? (hay ${Number(x.existencia)})`, '1');
          if (texto === null) return;
          const cantidad = Number(texto);
          if (!(cantidad > 0) || cantidad > Number(x.existencia) || (x.esEquipo && !Number.isInteger(cantidad))) { mostrarMensaje(root, 'Escribe una cantidad válida, que no pase de la existencia.', 'error'); return; }
          b.disabled = true;
          try {
            const t = await api('POST', '/api/traspasos/solicitudes', { codtiOrigen: codti, codtiDestino: x.codti, lineas: [x.esEquipo ? { idprodmaster: x.idprodmaster, cantidad } : { codpro: x.codpro, cantidad }] });
            mostrarMensaje(root, `Solicitud #${t.folio || t.idtraspaso} enviada a ${x.tienda}. La ves en Traspasos.`, 'ok');
          } catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
          b.disabled = false;
        });
      } catch (err) {
        if (esta === busquedaTiendas) { conteo.textContent = ''; cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`; }
      }
    }, 350);
  };
  const refrescarListaInventario = () => {
    const conteo = document.getElementById('iv-conteo');
    if (document.getElementById('iv-todas').checked) { buscarEnTiendas(); return; }
    busquedaTiendas++;
    const q = document.getElementById('iv-buscar').value.trim();
    const cat = document.getElementById('iv-cat').value;
    const soloBajo = document.getElementById('iv-bajo-stock').checked;
    let lista = filtrarProductos(productosInv, q);
    if (cat) lista = lista.filter(p => (p.categoriaPrincipal || p.nombreCategoria) === cat);
    if (soloBajo) lista = lista.filter(p => p.bajoStock);
    // lo que muestra la lista con los filtros de ahora
    conteo.textContent = lista.length === productosInv.length ? `${lista.length} productos` : `Mostrando ${lista.length} de ${productosInv.length} productos`;
    dibujarInventario(document.getElementById('iv-lista'), lista, verCosto);
  };
  const llenarCategorias = () => {
    const sel = document.getElementById('iv-cat');
    const actual = sel.value;
    const nombres = [...new Set(productosInv.map(p => p.categoriaPrincipal || p.nombreCategoria).filter(Boolean))].sort((a, b) => a.localeCompare(b, 'es'));
    sel.innerHTML = '<option value="">Todas las categorías</option>' + nombres.map(n => `<option value="${escapar(n)}">${escapar(n)}</option>`).join('');
    sel.value = nombres.includes(actual) ? actual : '';
  };
  const ponerKpis = () => {
    const con = productosInv.filter(p => p.tipo !== 'SERVICIO');
    document.getElementById('iv-k-total').textContent = String(productosInv.length);
    document.getElementById('iv-k-bajo').textContent = String(productosInv.filter(p => p.bajoStock).length);
    const valor = document.getElementById('iv-k-valor');
    if (valor) valor.textContent = formatoDinero(con.reduce((sum, p) => sum + Number(p.stock || 0) * Number(p.preciopro || 0), 0));
  };
  const contTienda = document.getElementById('iv-tienda');
  const cargar = async () => {
    if (codti == null) return;
    const cont = document.getElementById('iv-lista');
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      productosInv = await api('GET', `/api/productos/tienda/${codti}`);
      llenarCategorias();
      ponerKpis();
      refrescarListaInventario();
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  };

  if (SUPERIOR.includes(s.rol)) {
    contTienda.innerHTML = `<label class="obligatorio">Sucursal</label><select id="iv-codti"><option>Cargando...</option></select>`;
    try {
      const tiendas = await api('GET', '/api/tiendas'); // incluye el almacén: ahí se da de alta la mercancía antes de traspasarla a tiendas
      const sel = document.getElementById('iv-codti');
      sel.innerHTML = tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
      codti = tiendas.find(t => t.codti === s.codti)?.codti ?? tiendas[0]?.codti;
      if (codti != null) sel.value = codti;
      sel.onchange = () => { codti = Number(sel.value); cargar(); };
    } catch {
      contTienda.innerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    }
  } else {
    contTienda.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
  }

  document.getElementById('iv-equipos').onclick = () => navegar('#/equipos');
  document.getElementById('iv-buscar').addEventListener('input', refrescarListaInventario);
  document.getElementById('iv-bajo-stock').addEventListener('change', refrescarListaInventario);
  document.getElementById('iv-tipo').addEventListener('change', refrescarListaInventario);
  document.getElementById('iv-cat').addEventListener('change', refrescarListaInventario);
  document.getElementById('iv-todas').addEventListener('change', (e) => {
    document.getElementById('iv-cat').disabled = e.target.checked;
    document.getElementById('iv-bajo-stock').disabled = e.target.checked;
    document.getElementById('iv-tipo').style.display = e.target.checked ? '' : 'none';
    document.getElementById('iv-buscar').placeholder = e.target.checked ? 'Nombre, código o IMEI del artículo' : 'Nombre, código, marca o modelo';
    refrescarListaInventario();
  });
  cargar();

  if (document.getElementById('iv-catalogos')) document.getElementById('iv-catalogos').onclick = () => navegar('#/catalogos');
  if (document.getElementById('iv-nuevo')) {
    let categorias = null;
    document.getElementById('iv-nuevo').onclick = async () => {
      const cont = document.getElementById('iv-form');
      cont.classList.toggle('oculto');
      if (cont.classList.contains('oculto')) return;
      if (categorias === null) {
        try { categorias = await cargarCategorias(); } catch { categorias = []; }
      }
      dibujarFormularioProducto(cont, categorias, () => codti, () => { cont.classList.add('oculto'); cargar(); });
    };
  }
}

// ── Árbol de categorías ──────────────────────────────────────────────────
// Principal (define el comportamiento) → subcategoría 1 (Celular, Cargador, Reparación...; su código corto es el
// prefijo del código del artículo) → subcategoría 2 opcional (marca o trabajo). El artículo cuelga de la más profunda
// y su nombre completo se arma con el camino (solo las categorías marcadas "entra en el nombre") + el nombre del producto.

const TIPOS_PRINCIPAL = [
  { valor: 'CELULAR', texto: 'Equipos (se venden por IMEI o serie)' },
  { valor: 'ACCESORIO', texto: 'Accesorios (por piezas)' },
  { valor: 'SERVICIO', texto: 'Servicios (sin inventario)' },
  { valor: 'REFACCION', texto: 'Refacciones (piezas del taller)' },
];

async function cargarCategorias() {
  const planas = [];
  const aplanar = (lista) => { for (const c of lista) { planas.push(c); if (c.subcategorias) aplanar(c.subcategorias); } };
  aplanar(await api('GET', '/api/categorias'));
  return planas;
}

const hijosDeCategoria = (categorias, idPadre) => categorias.filter(c => (c.idCategoriaSuperior ?? null) === (idPadre ?? null));

/** Camino desde la categoría principal hasta la indicada. */
function rutaDeCategoria(categorias, idcat) {
  const ruta = [];
  for (let c = categorias.find(x => x.idcat === idcat); c && ruta.length < 6; c = categorias.find(x => x.idcat === c.idCategoriaSuperior)) ruta.unshift(c);
  return ruta;
}

/** El nombre completo que tendrá el artículo: lo mismo que arma el servidor. */
function nombreArmadoDeArticulo(categorias, idHoja, descripcion, color) {
  const partes = rutaDeCategoria(categorias, idHoja).filter(c => c.incluirEnNombre !== false).map(c => c.nombre);
  if (descripcion && descripcion.trim()) partes.push(descripcion.trim());
  if (color && color.trim()) partes.push(color.trim());
  return partes.join(' ').replace(/\s+/g, ' ').trim();
}

/** Descripciones guardadas de una categoría (se eligen de la lista para reutilizarlas, como una subcategoría más). */
async function cargarDescripciones(idCategoria) {
  if (!idCategoria) return [];
  try { return await api('GET', '/api/descripciones?idCategoria=' + idCategoria); } catch { return []; }
}

/** Copia un texto al portapapeles y lo avisa. */
async function copiarTexto(texto, que) {
  try {
    await navigator.clipboard.writeText(texto);
  } catch {
    // sin permiso de portapapeles (o sin https): la forma de antes
    const t = document.createElement('textarea');
    t.value = texto;
    document.body.appendChild(t);
    t.select();
    const ok = document.execCommand('copy');
    t.remove();
    if (!ok) { mostrarMensaje(root, 'No se pudo copiar. Cópialo a mano: ' + texto, 'error'); return; }
  }
  mostrarMensaje(root, `${que} copiado: ${texto}`, 'ok');
}

/** Los IMEI o series disponibles de un equipo en una tienda, para verlos y copiarlos; tocar otra vez los esconde. */
async function verImeisDeTienda(x, cont, buscado) {
  if (cont.innerHTML) { cont.innerHTML = ''; return; }
  cont.innerHTML = '<div class="ayuda">Cargando...</div>';
  try {
    const unidades = (await api('GET', `/api/equipos/tienda/${x.codti}`)).filter(u => u.estado === 'DISPONIBLE' && u.idprodmaster === x.idprodmaster);
    // si se llegó buscando un IMEI, ese va primero
    const q = (buscado || '').toLowerCase();
    unidades.sort((a, b) => Number(b.imei.toLowerCase().includes(q)) - Number(a.imei.toLowerCase().includes(q)));
    cont.innerHTML = !unidades.length ? '<div class="ayuda">Esa tienda ya no tiene unidades disponibles.</div>' : unidades.map(u => `
      <div class="detalle-fila"><span class="k"><strong>${escapar(u.imei)}</strong> · ${formatoDinero(u.precioVenta)}${u.condicion && u.condicion !== 'NUEVO' ? ' · ' + escapar(u.condicion.toLowerCase()) : ''}</span>
        <span class="v"><button type="button" class="btn btn-gris btn-chico" data-imei="${escapar(u.imei)}">Copiar</button></span></div>`).join('')
      + (unidades.length > 1 ? '<button type="button" class="btn btn-gris btn-chico" data-todos style="margin-top:6px;">Copiar todos</button>' : '');
    cont.querySelectorAll('[data-imei]').forEach(b => b.onclick = () => copiarTexto(b.dataset.imei, 'IMEI'));
    const todos = cont.querySelector('[data-todos]');
    if (todos) todos.onclick = () => copiarTexto(unidades.map(u => u.imei).join('\n'), 'Lista de IMEI');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

/** Formulario para crear una descripción nueva en la categoría; si ya existe una igual, el servidor devuelve esa. */
function formularioNuevaDescripcion(cont, hoja, alCrear) {
  cont.classList.remove('oculto');
  cont.innerHTML = `
    <div class="tarjeta" style="background:var(--gris-claro);">
      <h2 style="margin-top:0;">Nueva descripción en ${escapar(hoja.nombre)}</h2>
      <label class="obligatorio">Descripción</label>
      <input id="nd-nombre" maxlength="120" placeholder="Ej. A16 4/128gb (sin el color)">
      <div class="ayuda">Se guarda para elegirla otra vez (por ejemplo con otro color). El color va aparte.</div>
      <div class="grupo-botones">
        <button id="nd-guardar" class="btn btn-azul btn-chico">Guardar</button>
        <button id="nd-cancelar" class="btn btn-gris btn-chico">Cancelar</button>
      </div>
    </div>`;
  document.getElementById('nd-cancelar').onclick = () => { cont.classList.add('oculto'); cont.innerHTML = ''; };
  document.getElementById('nd-guardar').onclick = async (e) => {
    const nombre = document.getElementById('nd-nombre').value.trim();
    if (!nombre) { mostrarMensaje(root, 'Escribe la descripción.', 'error'); return; }
    e.target.disabled = true;
    try {
      const d = await api('POST', '/api/descripciones', { idCategoria: hoja.idcat, nombre });
      cont.classList.add('oculto');
      cont.innerHTML = '';
      alCrear(d);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

/**
 * Formulario para crear una categoría dentro de `cont`. nivel 1 = principal (pide el tipo), 2 = subcategoría 1 (pide el
 * código corto), 3 = subcategoría 2. alCrear recibe la categoría creada.
 */
function formularioNuevaCategoria(cont, nivel, padre, alCrear) {
  const nombres = { 1: 'categoría principal', 2: 'subcategoría 1', 3: 'subcategoría 2' };
  cont.classList.remove('oculto');
  cont.innerHTML = `
    <div class="tarjeta" style="background:var(--gris-claro);">
      <h2 style="margin-top:0;">Nueva ${nombres[nivel]}${padre ? ' en ' + escapar(padre.nombre) : ''}</h2>
      <label class="obligatorio">Nombre</label>
      <input id="nc-nombre" maxlength="50" placeholder="${nivel === 1 ? 'Ej. Accesorios' : nivel === 2 ? 'Ej. Cargador, Celular, Reparación' : 'Ej. Samsung, Cambio de Pantalla'}">
      ${nivel === 1 ? `
        <label class="obligatorio">Comportamiento</label>
        <select id="nc-tipo">${TIPOS_PRINCIPAL.map(t => `<option value="${t.valor}">${t.texto}</option>`).join('')}</select>` : ''}
      ${nivel === 2 ? `
        <label class="obligatorio">Código corto</label>
        <input id="nc-codigo" maxlength="10" placeholder="Ej. CAR — es el inicio del código de sus productos (CAR-000001)">` : ''}
      ${nivel >= 2 ? `
        <label class="casilla"><input type="checkbox" id="nc-incluir" checked> Su nombre forma parte del nombre del producto</label>` : ''}
      <div class="grupo-botones">
        <button id="nc-guardar" class="btn btn-azul btn-chico">Guardar</button>
        <button id="nc-cancelar" class="btn btn-gris btn-chico">Cancelar</button>
      </div>
    </div>`;
  document.getElementById('nc-cancelar').onclick = () => { cont.classList.add('oculto'); cont.innerHTML = ''; };
  document.getElementById('nc-guardar').onclick = async (e) => {
    const nombreCat = document.getElementById('nc-nombre').value.trim();
    if (!nombreCat) { mostrarMensaje(root, 'Indica el nombre.', 'error'); return; }
    const cuerpo = { nombreCat, idCategoriaSuperior: padre ? padre.idcat : null };
    if (nivel === 1) cuerpo.tipo = document.getElementById('nc-tipo').value;
    if (nivel === 2) {
      cuerpo.codigo = document.getElementById('nc-codigo').value.trim();
      if (!cuerpo.codigo) { mostrarMensaje(root, 'Indica el código corto.', 'error'); return; }
    }
    if (nivel >= 2) cuerpo.incluirEnNombre = document.getElementById('nc-incluir').checked;
    e.target.disabled = true;
    try {
      const nueva = await api('POST', '/api/categorias', cuerpo);
      cont.classList.add('oculto');
      cont.innerHTML = '';
      mostrarMensaje(root, `"${nueva.nombre}" creada.`, 'ok');
      alCrear(nueva);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

function dibujarFormularioProducto(cont, categorias, obtenerCodti, alGuardar) {
  cont.innerHTML = `
    <div class="tarjeta">
      <h2 style="margin-top:0;">Nuevo producto</h2>
      <label class="obligatorio">Categoría principal</label>
      <div class="fila">
        <select id="np-principal"></select>
        <button id="np-nueva-principal" class="btn btn-azul btn-chico" style="flex:0 0 auto;">+ Nueva</button>
      </div>
      <label class="obligatorio">Subcategoría 1</label>
      <div class="fila">
        <select id="np-sub1"></select>
        <button id="np-nueva-sub1" class="btn btn-azul btn-chico" style="flex:0 0 auto;">+ Nueva</button>
      </div>
      <label>Subcategoría 2 <span class="ayuda" style="display:inline;">(opcional: marca, trabajo...)</span></label>
      <div class="fila">
        <select id="np-sub2"></select>
        <button id="np-nueva-sub2" class="btn btn-azul btn-chico" style="flex:0 0 auto;">+ Nueva</button>
      </div>
      <div id="np-categoria-form" class="oculto"></div>
      <label>Descripción del producto <span class="ayuda" style="display:inline;">(modelo, medida...; sin el color)</span></label>
      <div class="fila">
        <select id="np-descripcion"><option value="">(sin descripción)</option></select>
        <button id="np-nueva-descripcion" class="btn btn-azul btn-chico" style="flex:0 0 auto;">+ Nueva</button>
        <button id="np-eliminar-descripcion" class="btn btn-rojo btn-chico" style="flex:0 0 auto;" title="Eliminar la descripción elegida">${ic('trash-2')}</button>
      </div>
      <div id="np-descripcion-form" class="oculto"></div>
      <label>Color <span class="ayuda" style="display:inline;">(opcional)</span></label>
      <select id="np-color"><option value="">(sin color)</option></select>
      <div class="ayuda" style="margin:6px 0 2px 0;">Se registrará como: <strong id="np-vista-previa">—</strong></div>
      <label class="obligatorio">Proveedor</label>
      <select id="np-proveedor"><option value="">Cargando proveedores...</option></select>
      <div id="np-extra"></div>
      <label class="obligatorio">Precio de compra</label>
      <input id="np-precio-compra" type="number" inputmode="decimal" min="0" step="0.01">
      <label class="obligatorio">Precio de venta</label>
      <input id="np-precio-venta" type="number" inputmode="decimal" min="0" step="0.01">
      <label>Días de garantía</label>
      <input id="np-garantia" type="number" inputmode="numeric" min="0" placeholder="Opcional">
      <button id="np-guardar" class="btn btn-verde">Guardar producto</button>
    </div>`;

  const selPrincipal = document.getElementById('np-principal');
  const selSub1 = document.getElementById('np-sub1');
  const selSub2 = document.getElementById('np-sub2');
  const selDescripcion = document.getElementById('np-descripcion');
  const contDescripcion = document.getElementById('np-descripcion-form');
  let colores = [];
  let descripciones = [];
  const contForm = document.getElementById('np-categoria-form');
  const opciones = (lista, vacio) => (vacio ? `<option value="">${vacio}</option>` : '') + lista.map(c => `<option value="${c.idcat}">${escapar(c.nombre)}</option>`).join('');
  const principalActual = () => categorias.find(c => c.idcat === Number(selPrincipal.value)) || null;
  const sub1Actual = () => categorias.find(c => c.idcat === Number(selSub1.value)) || null;
  const sub2Actual = () => categorias.find(c => c.idcat === Number(selSub2.value)) || null;

  function dibujarExtra() {
    const tipo = principalActual()?.tipo;
    const extra = document.getElementById('np-extra');
    if (tipo === 'CELULAR' || tipo === 'TABLET') {
      extra.innerHTML = `
        <label class="obligatorio">IMEIs (uno por línea)</label>
        <textarea id="np-imeis" placeholder="Un IMEI o serie por línea. El stock inicial es la cantidad que captures aquí."></textarea>`;
    } else if (tipo === 'SERVICIO') {
      extra.innerHTML = `
        <label style="display:flex;align-items:center;gap:8px;font-weight:400;">
          <input type="checkbox" id="np-reparacion" style="width:auto;"> Es mano de obra del taller (se agrega a las órdenes de reparación, no se cobra en caja)
        </label>`;
    } else {
      extra.innerHTML = `
        <label class="obligatorio">Stock inicial</label>
        <input id="np-stock" type="number" inputmode="decimal" min="0" step="1" value="1">`;
    }
  }

  const selColorActual = () => colores.find(c => c.id === Number(document.getElementById('np-color').value)) || null;
  const descripcionActual = () => descripciones.find(d => d.id === Number(selDescripcion.value)) || null;

  function vistaPrevia() {
    const hoja = sub2Actual() || sub1Actual();
    document.getElementById('np-vista-previa').textContent = hoja
      ? nombreArmadoDeArticulo(categorias, hoja.idcat, descripcionActual()?.nombre, selColorActual()?.nombre) : '—';
  }

  // Las descripciones guardadas de la categoría elegida (la más profunda): se eligen, o se crea una con "+ Nueva".
  async function llenarDescripciones(elegida) {
    const hoja = sub2Actual() || sub1Actual();
    descripciones = hoja ? await cargarDescripciones(hoja.idcat) : [];
    selDescripcion.innerHTML = '<option value="">(sin descripción)</option>' + descripciones.map(d => `<option value="${d.id}">${escapar(d.nombre)}</option>`).join('');
    if (elegida != null) selDescripcion.value = elegida;
    document.getElementById('np-nueva-descripcion').disabled = !hoja;
    vistaPrevia();
  }

  function dibujarNiveles(elegir = {}) {
    selPrincipal.innerHTML = opciones(hijosDeCategoria(categorias, null)) || '<option value="">Sin categorías</option>';
    if (elegir.principal != null) selPrincipal.value = elegir.principal;
    const p = principalActual();
    const subs1 = p ? hijosDeCategoria(categorias, p.idcat) : [];
    selSub1.innerHTML = opciones(subs1) || '<option value="">Crea la primera con + Nueva</option>';
    if (elegir.sub1 != null) selSub1.value = elegir.sub1;
    const s1 = sub1Actual();
    const subs2 = s1 ? hijosDeCategoria(categorias, s1.idcat) : [];
    selSub2.innerHTML = opciones(subs2, '(ninguna)');
    if (elegir.sub2 != null) selSub2.value = elegir.sub2;
    document.getElementById('np-nueva-sub1').disabled = !p;
    document.getElementById('np-nueva-sub2').disabled = !s1;
    dibujarExtra();
    vistaPrevia();
    llenarDescripciones();
  }
  dibujarNiveles();

  // Proveedor (obligatorio al registrar) y color (opcional): se piden a los catálogos al abrir el formulario.
  const selProveedor = document.getElementById('np-proveedor');
  const selColor = document.getElementById('np-color');
  (async () => {
    try {
      const [proveedores, listaColores] = await Promise.all([api('GET', '/api/catalogos/proveedores'), api('GET', '/api/catalogos/colores')]);
      colores = listaColores;
      selProveedor.innerHTML = '<option value="">Elige el proveedor...</option>' +
        proveedores.slice().sort((a, b) => (a.nombreCorto || '').localeCompare(b.nombreCorto || '', 'es'))
          .map(p => `<option value="${p.id}">${escapar(p.nombreCorto)}</option>`).join('');
      selColor.innerHTML = '<option value="">(sin color)</option>' +
        colores.slice().sort((a, b) => a.nombre.localeCompare(b.nombre, 'es')).map(c => `<option value="${c.id}">${escapar(c.nombre)}</option>`).join('');
    } catch {
      selProveedor.innerHTML = '<option value="">No se pudo cargar la lista de proveedores</option>';
    }
  })();

  selPrincipal.onchange = () => dibujarNiveles({ principal: selPrincipal.value });
  selSub1.onchange = () => dibujarNiveles({ principal: selPrincipal.value, sub1: selSub1.value });
  selSub2.onchange = () => { vistaPrevia(); llenarDescripciones(); };
  selDescripcion.onchange = vistaPrevia;
  selColor.onchange = vistaPrevia;
  document.getElementById('np-nueva-descripcion').onclick = () => {
    const hoja = sub2Actual() || sub1Actual();
    if (hoja) formularioNuevaDescripcion(contDescripcion, hoja, (d) => { llenarDescripciones(d.id); mostrarMensaje(root, `Descripción "${d.nombre}" lista para elegir.`, 'ok'); });
  };

  document.getElementById('np-eliminar-descripcion').onclick = async () => {
    const d = descripcionActual();
    if (!d) { mostrarMensaje(root, 'Elige primero la descripción que quieres eliminar.', 'error'); return; }
    if (!confirm(`¿Eliminar la descripción "${d.nombre}"? Solo se puede si ningún artículo la usa.`)) return;
    try {
      await api('DELETE', '/api/descripciones/' + d.id);
      mostrarMensaje(root, 'Descripción eliminada.', 'ok');
      llenarDescripciones();
    } catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
  };

  document.getElementById('np-nueva-principal').onclick = () =>
    formularioNuevaCategoria(contForm, 1, null, (n) => { categorias.push(n); dibujarNiveles({ principal: n.idcat }); });
  document.getElementById('np-nueva-sub1').onclick = () => {
    const p = principalActual();
    if (p) formularioNuevaCategoria(contForm, 2, p, (n) => { categorias.push(n); dibujarNiveles({ principal: p.idcat, sub1: n.idcat }); });
  };
  document.getElementById('np-nueva-sub2').onclick = () => {
    const p = principalActual(), s1 = sub1Actual();
    if (s1) formularioNuevaCategoria(contForm, 3, s1, (n) => { categorias.push(n); dibujarNiveles({ principal: p.idcat, sub1: s1.idcat, sub2: n.idcat }); });
  };

  document.getElementById('np-guardar').onclick = async (e) => {
    const principal = principalActual(), sub1 = sub1Actual(), hoja = sub2Actual() || sub1;
    if (!principal || !sub1 || !hoja) { mostrarMensaje(root, 'Elige la categoría principal y la subcategoría 1 (o crea una con + Nueva).', 'error'); return; }
    const tipo = principal.tipo;
    const esEquipo = tipo === 'CELULAR' || tipo === 'TABLET';
    const esServicio = tipo === 'SERVICIO';
    if (!selProveedor.value) { mostrarMensaje(root, 'Elige el proveedor del producto (si no está, agrégalo en Catálogos → Proveedores).', 'error'); return; }
    const precioCompra = Number(document.getElementById('np-precio-compra').value);
    const precioVenta = Number(document.getElementById('np-precio-venta').value);
    if ((!precioCompra && !esServicio) || precioCompra < 0) { mostrarMensaje(root, 'Indica el precio de compra.', 'error'); return; }
    if (!precioVenta || precioVenta <= 0) { mostrarMensaje(root, 'Indica el precio de venta.', 'error'); return; }

    const payload = {
      idCategoria: hoja.idcat,
      idDescripcion: selDescripcion.value ? Number(selDescripcion.value) : null,
      codti: obtenerCodti(),
      precioCompra: precioCompra || 0,
      precioVenta,
      idProveedor: Number(selProveedor.value),
      idColor: selColor.value ? Number(selColor.value) : null,
      diasGarantia: document.getElementById('np-garantia').value ? Number(document.getElementById('np-garantia').value) : null,
    };
    if (esEquipo) {
      const imeis = document.getElementById('np-imeis').value.split('\n').map(s => s.trim()).filter(Boolean);
      if (imeis.length === 0) { mostrarMensaje(root, 'Captura al menos un IMEI.', 'error'); return; }
      payload.imeis = imeis;
      payload.stock = imeis.length;
    } else if (esServicio) {
      payload.paraReparacion = document.getElementById('np-reparacion').checked;
      payload.stock = 0;
    } else {
      const stock = Number(document.getElementById('np-stock').value);
      if (!stock || stock < 0) { mostrarMensaje(root, 'Indica el stock inicial.', 'error'); return; }
      payload.stock = stock;
    }

    e.target.disabled = true;
    e.target.innerHTML = '<span class="spinner"></span> Guardando...';
    try {
      const nuevo = await api('POST', '/api/productos', payload);
      mostrarMensaje(root, `Producto "${nuevo.nombreProductoMaster}" registrado.`, 'ok');
      alGuardar();
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
      e.target.textContent = 'Guardar producto';
    }
  };
}

const INVENTARIO_MAX_TARJETAS = 100;
function dibujarInventario(cont, productos, verCosto) {
  if (productos.length === 0) { cont.innerHTML = '<div class="vacio">No hay productos que mostrar.</div>'; return; }
  const aviso = productos.length > INVENTARIO_MAX_TARJETAS
    ? `<div class="ayuda" style="margin:6px 0;">Mostrando ${INVENTARIO_MAX_TARJETAS} de ${productos.length} productos: escribe arriba para buscar el que necesitas.</div>` : '';
  const lista = productos.slice(0, INVENTARIO_MAX_TARJETAS);
  const claveStock = (p) => Number(p.stock) <= 0 ? 'rojo' : (p.bajoStock ? 'ambar' : 'verde');
  const tabla = `
    <div class="tabla-cont">
      <table class="tabla">
        <thead><tr><th>Código</th><th>Nombre</th><th>Categoría</th>${verCosto ? '<th>Costo</th>' : ''}<th>Precio</th><th>Stock</th><th>Proveedor</th></tr></thead>
        <tbody>${lista.map(p => `
          <tr data-codti="${p.codti}~${escapar(p.codpro)}">
            <td>${escapar(p.codpro)}</td>
            <td class="tabla-nombre">${escapar(p.nombreProductoMaster)}</td>
            <td>${escapar(p.categoriaPrincipal || p.nombreCategoria || '')}</td>
            ${verCosto ? `<td>${formatoDinero(p.preciopro)}</td>` : ''}
            <td class="tabla-precio">${formatoDinero(p.preciopub)}</td>
            <td>${p.tipo === 'SERVICIO' ? '<span class="stock-pill infinito" title="Un servicio no se agota">∞</span>' : `<span class="stock-pill ${claveStock(p)}">${Number(p.stock)}</span>`}</td>
            <td>${escapar(p.proveedor?.nombreCorto || '—')}</td>
          </tr>`).join('')}
        </tbody>
      </table>
    </div>`;
  const tarjetas = '<div class="inv-tarjetas">' + lista.map(p => `
    <div class="orden-item" data-codti="${p.codti}~${escapar(p.codpro)}">
      <div class="orden-cab">
        <span class="orden-folio">${TIPO_ICONO[p.tipo] || ''} ${escapar(p.nombreProductoMaster)}</span>
        ${p.bajoStock ? '<span class="pastilla error">' + ic('triangle-alert') + ' Bajo stock</span>' : ''}
      </div>
      <div class="orden-cliente">${escapar(p.codpro)} · ${escapar(p.nombreCategoria || '')}</div>
      <div class="orden-meta">
        <span class="orden-fecha">${formatoDinero(p.preciopub)}</span>
        <span style="font-weight:700;">${p.tipo === 'SERVICIO' ? 'Stock: ∞' : 'Stock: ' + Number(p.stock)}</span>
      </div>
    </div>`).join('') + '</div>';
  cont.innerHTML = aviso + tabla + tarjetas;
  cont.querySelectorAll('[data-codti]').forEach(el => el.onclick = () => navegar('#/producto/' + el.dataset.codti));
}

async function pantallaProductoDetalle(param) {
  const [codti, codpro] = param.split('~');
  const s = Sesion.obtener();
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let p;
  try {
    const productos = await api('GET', `/api/productos/tienda/${codti}`);
    p = productos.find(x => x.codpro === codpro);
    if (!p) throw new ApiError('No se encontró el producto.', {});
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/inventario')">Ir a inventario</button></div>`;
    return;
  }

  const puedeEditar = Sesion.tiene('INVENTARIO_AJUSTAR');      // ajustar stock y ver los movimientos
  const verCostoProducto = Sesion.tiene('COSTOS_VER');
  const puedeEditarDatos = puedeEditarArticulos();             // cambiar precios y datos: en «Editar artículos»
  const rutaCategoria = [p.categoriaPrincipal, p.subcategoria1, p.subcategoria2].filter(Boolean).join(' › ') || p.nombreCategoria || '';
  root.innerHTML = `
    <button class="enlace" id="pd-volver" style="margin-bottom:6px;">${ic('arrow-left')} Volver a inventario</button>
    ${cabeceraPantalla(`${TIPO_ICONO[p.tipo] || ''} ${escapar(p.nombreProductoMaster)}`, `${escapar(p.codpro)}${rutaCategoria ? ' · ' + escapar(rutaCategoria) : ''}`,
      (p.bajoStock ? '<span class="pastilla error">' + ic('triangle-alert') + ' Bajo stock</span>' : '') +
      (Sesion.tiene('AUDITORIA') ? `<button class="btn btn-gris" onclick="navegar('#/auditoria/producto-master~${p.idProductoMaster}')">${ic('history')} Historial del artículo</button>
      <button class="btn btn-gris" onclick="navegar('#/auditoria/producto~${p.idproducto}')">${ic('history')} Historial de esta sucursal</button>` : '') +
      (puedeEditarDatos ? `<button id="pd-editar" class="btn btn-azul">${ic('clipboard-pen')} Editar artículo</button>` : ''))}
    <div class="kp-h">
      ${p.tipo !== 'SERVICIO' ? kpiH(p.bajoStock ? 'c4' : 'c3', 'package', String(Number(p.stock)), 'En existencia' + (Number(p.stockMinimo) > 0 ? ' (mínimo ' + Number(p.stockMinimo) + ')' : '')) : kpiH('c3', 'package', '∞', 'Existencias (un servicio no se agota)')}
      ${kpiH('c1', 'banknote', formatoDinero(p.preciopub), 'Precio de venta')}
      ${verCostoProducto ? kpiH('c5', 'tags', formatoDinero(p.preciopro), 'Precio de compra') : ''}
      ${p.diasGarantia ? kpiH('c2', 'shield-check', p.diasGarantia + ' días', 'Garantía') : ''}
    </div>
    <div class="det-grid">
    <div class="det-izq">
    <div class="tarjeta">
      <h2>Información del producto</h2>
      <div class="detalle-fila"><span class="k">Código</span><span class="v">${escapar(p.codpro)}</span></div>
      ${!p.categoriaPrincipal && p.marca ? `<div class="detalle-fila"><span class="k">Marca / Modelo</span><span class="v">${escapar(p.marca)} ${escapar(p.modelo)}</span></div>` : ''}
      <div class="detalle-fila"><span class="k">Categoría</span><span class="v">${escapar([p.categoriaPrincipal, p.subcategoria1, p.subcategoria2].filter(Boolean).join(' › ') || p.nombreCategoria || '—')}</span></div>
      ${p.descripcion ? `<div class="detalle-fila"><span class="k">Descripción</span><span class="v">${escapar(p.descripcion)}</span></div>` : ''}
      ${p.compatibilidad ? `<div class="detalle-fila"><span class="k">Compatibilidad</span><span class="v">${escapar(p.compatibilidad)}</span></div>` : ''}
      ${p.proveedor ? `<div class="detalle-fila"><span class="k">Proveedor</span><span class="v">${escapar(p.proveedor.nombreCorto || p.proveedor.nombreFiscal || '')}</span></div>` : ''}
      ${p.nombreProducto ? `<div class="detalle-fila"><span class="k">Descripción</span><span class="v">${escapar(p.nombreProducto)}</span></div>` : ''}
      ${(p.colorArticulo || p.color) ? `<div class="detalle-fila"><span class="k">Color</span><span class="v">${escapar(p.colorArticulo || p.color.nombre)}</span></div>` : ''}
    </div>

    ${puedeEditar ? `
    <div id="pd-historial-cont" class="tarjeta">
      <h2>Últimos movimientos</h2>
      <div id="pd-historial"><div class="vacio">Cargando...</div></div>
    </div>` : ''}
    </div>
    <div class="det-der">
    ${p.tipo === 'CELULAR' && p.imeisDisponibles?.length ? `
    <div class="tarjeta">
      <h2>Unidades disponibles (${p.imeisDisponibles.length})</h2>
      ${p.imeisDisponibles.map(u => `
        <div class="detalle-fila"><span class="k">${escapar(u.imei)} · ${escapar(u.condicion)}</span><span class="v">${formatoDinero(u.precioVenta)}</span></div>
      `).join('')}
    </div>` : ''}
    ${puedeEditar ? `
    ${p.tipo === 'ACCESORIO' || p.tipo === 'REFACCION' ? `
    <div class="tarjeta">
      <h2>Ajustar stock</h2>
      <label class="obligatorio">Tipo de movimiento</label>
      <select id="pd-tipo-mov">
        <option value="ENTRADA">Entrada (suma al stock)</option>
        <option value="SALIDA">Salida (resta del stock)</option>
        <option value="AJUSTE">Ajuste (deja el valor exacto)</option>
      </select>
      <label class="obligatorio">Cantidad</label>
      <input id="pd-cantidad" type="number" inputmode="decimal" min="0" step="1">
      <label class="obligatorio">Motivo</label>
      <input id="pd-comentario" placeholder="Ej. conteo físico, mercancía dañada...">
      <button id="pd-guardar-stock" class="btn btn-verde">Registrar movimiento</button>
    </div>` : ''}` : ''}
    </div>
    </div>`;

  document.getElementById('pd-volver').onclick = () => navegar('#/inventario');
  if (puedeEditarDatos) {
    document.getElementById('pd-editar').onclick = () => navegar(`#/editar-articulos/${encodeURIComponent(codpro)}`);
  }
  if (puedeEditar) {
    const btnStock = document.getElementById('pd-guardar-stock');
    if (btnStock) {
      btnStock.onclick = async (e) => {
        const cantidad = Number(document.getElementById('pd-cantidad').value);
        const comentario = document.getElementById('pd-comentario').value.trim();
        if (!cantidad || cantidad < 0) { mostrarMensaje(root, 'Indica una cantidad válida.', 'error'); return; }
        if (!comentario) { mostrarMensaje(root, 'Indica el motivo del movimiento.', 'error'); return; }
        e.target.disabled = true;
        try {
          await api('PATCH', `/api/productos/${encodeURIComponent(codpro)}/stock?codti=${encodeURIComponent(codti)}`, {
            tipo: document.getElementById('pd-tipo-mov').value, cantidad, comentario,
          });
          mostrarMensaje(root, 'Movimiento registrado.', 'ok');
          setTimeout(() => pantallaProductoDetalle(param), 600);
        } catch (err) {
          mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
          e.target.disabled = false;
        }
      };
    }

    cargarHistorialInventario(codti, codpro);
  }
}

/** Los movimientos de existencia de un artículo en los últimos 30 días, para su detalle. */
async function cargarHistorialInventario(codti, codpro) {
  const cont = document.getElementById('pd-historial');
  if (!cont) return;
  try {
    const movs = await api('GET', `/api/productos/tienda/${codti}/movimientos?codpro=${encodeURIComponent(codpro)}`);
    cont.innerHTML = movs.length === 0 ? '<div class="vacio">Sin movimientos en los últimos 30 días.</div>' : movs.slice(0, 20).map(m => `
      <div class="historial-item">
        <div class="historial-comentario">${escapar(m.tipoDisplay)}: ${m.cantidad > 0 ? '+' : ''}${Number(m.cantidad)} (${Number(m.stockAntes)} → ${Number(m.stockDespues)})</div>
        <div class="historial-meta">${escapar(m.usuario)} · ${formatoFecha(m.fecha)}${m.motivo ? ' · ' + escapar(m.motivo) : ''}</div>
      </div>`).join('');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

// ── Caja ─────────────────────────────────────────────────────────────────

async function pantallaCaja() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('CAJA_MOVIMIENTOS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver caja.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('receipt') + ' Caja', 'Saldo y movimientos de efectivo', `<button id="cj-nuevo" class="btn btn-azul">${ic('plus')} Nuevo movimiento</button>`)}
    <div class="tarjeta iv-filtros">
      <div id="cj-tienda"></div>
      <div id="cj-caja"></div>
    </div>
    <div id="cj-form" class="oculto"></div>
    <div id="cj-turno"></div>
    <div id="cj-turno-form"></div>
    <div id="cj-saldo"></div>
    <div class="tarjeta">
      <h2>Movimientos de hoy</h2>
      <div id="cj-lista"><div class="vacio">Cargando...</div></div>
    </div>
    <div class="tarjeta">
      <h2 class="h2-ic">${ic('history')} Historial de cortes</h2>
      <div id="cj-cortes"><div class="vacio">Cargando...</div></div>
    </div>`;

  let codti = s.codti;
  let idCaja = null;
  let motivos = [];

  async function cargarCajaYSaldo() {
    if (codti == null) return;
    const contCaja = document.getElementById('cj-caja');
    try {
      const cajas = await api('GET', '/api/cajas/tienda/' + codti);
      let html = '';
      idCaja = null;
      if (cajas.length === 0) {
        html = '<div class="mensaje info">Esta sucursal no tiene cajas.</div>';
      } else if (cajas.length > 1) {
        html = `<label>Caja</label><select id="cj-idcaja">${cajas.map(c => `<option value="${c.idCaja}">${escapar(c.nombreCaja)}</option>`).join('')}</select>`;
        idCaja = cajas.find(c => c.esCajaPrincipal)?.idCaja ?? cajas[0].idCaja;
      } else {
        idCaja = cajas[0].idCaja;
      }
      if (Sesion.tiene('CAJA_CONFIG')) {
        html += `<button id="cj-nueva-caja" class="btn btn-gris btn-chico" style="margin-top:8px;">+ Nueva caja</button><div id="cj-caja-form" class="oculto"></div>`;
      }
      contCaja.innerHTML = html;
      if (cajas.length > 1) {
        document.getElementById('cj-idcaja').value = idCaja;
        document.getElementById('cj-idcaja').onchange = (e) => { idCaja = Number(e.target.value); cargarSaldoYMovimientos(); };
      }
      if (Sesion.tiene('CAJA_CONFIG')) {
        document.getElementById('cj-nueva-caja').onclick = () => {
          const contForm = document.getElementById('cj-caja-form');
          contForm.classList.toggle('oculto');
          if (contForm.classList.contains('oculto')) return;
          contForm.innerHTML = `
            <div class="tarjeta">
              <label class="obligatorio">Nombre de la caja</label>
              <input id="ncj-nombre" placeholder="Ej. Caja 2, Caja mostrador">
              <button id="ncj-guardar" class="btn btn-verde">Guardar caja</button>
            </div>`;
          document.getElementById('ncj-guardar').onclick = async (e) => {
            const nombreCaja = document.getElementById('ncj-nombre').value.trim();
            if (!nombreCaja) { mostrarMensaje(root, 'Indica el nombre de la caja.', 'error'); return; }
            e.target.disabled = true;
            try {
              await api('POST', '/api/cajas', { nombreCaja, codti });
              mostrarMensaje(root, `Caja "${nombreCaja}" creada.`, 'ok');
              cargarCajaYSaldo();
            } catch (err) {
              mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
              e.target.disabled = false;
            }
          };
        };
      }
      if (idCaja != null) cargarSaldoYMovimientos();
    } catch (err) {
      contCaja.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }

  /** El turno de la caja (abierta o cerrada) con sus botones, y el historial de cortes. */
  async function cargarTurnoYCortes() {
    const cont = document.getElementById('cj-turno');
    const contForm = document.getElementById('cj-turno-form');
    contForm.innerHTML = '';
    try {
      const t = await api('GET', `/api/cajas/${idCaja}/sesion`);
      if (t.abierta) {
        cont.innerHTML = `
          <div class="tarjeta turno turno-abierto">
            <div><span class="punto-estado verde"></span><strong>Caja abierta</strong> desde ${formatoFecha(t.fechaApertura)} por ${escapar(t.usuarioApertura)}</div>
            ${cuentaDelCajon(t)}
            <div class="grupo-botones"><button id="cj-cerrar" class="btn btn-azul btn-chico">${ic('lock')} Cerrar caja (corte)</button></div>
          </div>`;
        document.getElementById('cj-cerrar').onclick = () => formularioCerrarCaja(contForm, idCaja, t, (corte) => { navegar('#/corte/' + corte.idsesionCaja); });
      } else {
        cont.innerHTML = `
          <div class="tarjeta turno turno-cerrado">
            <div><span class="punto-estado ambar"></span><strong>Caja cerrada</strong></div>
            <div class="ayuda">Ábrela con su fondo inicial para poder cobrar y mover efectivo.</div>
            <div class="grupo-botones"><button id="cj-abrir" class="btn btn-azul btn-chico">${ic('lock-open')} Abrir caja</button></div>
          </div>`;
        document.getElementById('cj-abrir').onclick = () => formularioAbrirCaja(contForm, idCaja, t.nombreCaja, t.fondoSugerido, cargarSaldoYMovimientos);
      }
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
    const contCortes = document.getElementById('cj-cortes');
    try {
      const cortes = await api('GET', `/api/cajas/${idCaja}/sesiones?limite=30`);
      contCortes.innerHTML = cortes.length === 0 ? '<div class="vacio">Aún no hay cortes.</div>' : `
        <div class="tabla-cont"><table class="tabla">
          <thead><tr><th>#</th><th>Apertura</th><th>Cierre</th><th>Abrió</th><th>Cerró</th><th>Fondo</th><th>Esperado</th><th>Contado</th><th>Diferencia</th><th>Nómina</th></tr></thead>
          <tbody>${cortes.map(c => `
            <tr data-id="${c.idsesionCaja}">
              <td>${c.idsesionCaja}${c.corregido ? ' <span title="Un administrador corrigió el cierre" style="color:#0369a1;">✎</span>' : ''}</td><td>${formatoFecha(c.fechaApertura)}</td><td>${c.abierta ? 'abierta' : formatoFecha(c.fechaCierre)}</td>
              <td>${escapar(c.usuarioApertura || '')}</td><td>${escapar(c.usuarioCierre || '')}</td>
              <td>${formatoDinero(c.fondoInicial)}</td>
              <td>${c.abierta ? '' : formatoDinero(c.efectivoEsperado)}</td><td>${c.abierta ? '' : formatoDinero(c.efectivoContado)}</td>
              <td class="${Number(c.diferencia) < -0.004 ? 'monto-rojo' : (Number(c.diferencia) > 0.004 ? 'dias-pos' : '')}">${c.abierta ? '' : formatoDinero(c.diferencia)}</td>
              <td>${escapar(c.estadoNomina || '')}</td>
            </tr>`).join('')}</tbody>
        </table></div>
        <div class="inv-tarjetas">${cortes.map(c => `
          <div class="orden-item" data-id="${c.idsesionCaja}">
            <div class="orden-cab"><span class="orden-folio">Corte #${c.idsesionCaja}</span><span class="pastilla ${c.abierta ? 'recibida' : 'lista'}">${c.abierta ? 'Abierta' : 'Cerrada'}</span></div>
            <div class="orden-cliente">${formatoFecha(c.fechaApertura)} · ${escapar(c.usuarioApertura || '')}</div>
            ${c.abierta ? '' : `<div class="orden-meta"><span class="orden-fecha">Contado ${formatoDinero(c.efectivoContado)}</span><span style="font-weight:700;">Dif. ${formatoDinero(c.diferencia)}</span></div>`}
          </div>`).join('')}</div>`;
      contCortes.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/corte/' + el.dataset.id));
    } catch { contCortes.innerHTML = '<div class="vacio">No se pudo cargar el historial.</div>'; }
  }

  async function cargarSaldoYMovimientos() {
    if (idCaja == null) return;
    cargarTurnoYCortes();
    const contSaldo = document.getElementById('cj-saldo');
    const contLista = document.getElementById('cj-lista');
    contSaldo.innerHTML = '<div class="vacio">Cargando...</div>';
    contLista.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      const saldo = await api('GET', `/api/cajas/${idCaja}/saldo`);
      contSaldo.innerHTML = `
        <div class="kp-h">
          ${kpiH('c3', 'banknote', formatoDinero(saldo.saldo), 'Saldo en caja')}
          ${kpiH('c1', 'trending-up', formatoDinero(saldo.totalEntradas), 'Entradas')}
          ${kpiH('c4', 'circle-dollar-sign', formatoDinero(saldo.totalSalidas), 'Salidas')}
          ${kpiH('c5', 'receipt', '…', 'Movimientos de hoy', 'cj-k-movs')}
        </div>`;
    } catch (err) {
      contSaldo.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
    try {
      const movs = await api('GET', `/api/cajas/${idCaja}/movimientos`);
      const kMovs = document.getElementById('cj-k-movs'); if (kMovs) kMovs.textContent = String(movs.length);
      contLista.innerHTML = movs.length === 0 ? '<div class="vacio">Sin movimientos hoy.</div>' : `
        <div class="tabla-cont"><table class="tabla">
          <thead><tr><th>Fecha</th><th>Tipo</th><th>Motivo</th><th>Monto</th><th>Usuario</th><th>Nota</th></tr></thead>
          <tbody>${movs.map(m => `
            <tr><td>${formatoFecha(m.fechaMov)}</td>
            <td><span class="pastilla ${m.tipo === 1 ? 'lista' : 'cancelada'}">${m.tipo === 1 ? 'Entrada' : 'Salida'}</span></td>
            <td class="tabla-nombre">${escapar(m.nombreMotivo)}</td>
            <td class="tabla-precio ${m.tipo === 1 ? 'monto-ok' : 'monto-rojo'}">${formatoDinero(m.monto)}</td>
            <td>${escapar(m.nombreEncargado)}</td><td>${escapar(m.observaciones || '')}</td></tr>`).join('')}</tbody>
        </table></div>
        <div class="inv-tarjetas">${movs.map(m => `
          <div class="historial-item">
            <div class="historial-comentario">${m.tipo === 1 ? ic('plus') : ic('minus')} ${escapar(m.nombreMotivo)} · ${formatoDinero(m.monto)}</div>
            <div class="historial-meta">${escapar(m.nombreEncargado)} · ${formatoFecha(m.fechaMov)}${m.observaciones ? ' · ' + escapar(m.observaciones) : ''}</div>
          </div>`).join('')}</div>`;
    } catch (err) {
      contLista.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }

  const contTienda = document.getElementById('cj-tienda');
  async function cargarTiendas(seleccionar) {
    contTienda.innerHTML = `
      <label class="obligatorio">Sucursal</label>
      <div class="fila">
        <select id="cj-codti"><option>Cargando...</option></select>
        <button id="cj-nueva-sucursal" class="btn btn-gris btn-chico" style="flex:0 0 auto;">+ Nueva</button>
      </div>
      <div id="cj-sucursal-form" class="oculto"></div>`;
    try {
      const tiendas = await api('GET', '/api/tiendas');
      const sel = document.getElementById('cj-codti');
      // La bodega también lleva caja: ahí llega el efectivo de las ventas de las tiendas
      const visibles = tiendas.filter(t => t.activo !== false);
      sel.innerHTML = visibles.map(t => `<option value="${t.codti}">${escapar(t.nombre)}${t.esAlmacen ? ' (bodega)' : ''}</option>`).join('');
      codti = seleccionar ?? (visibles.find(t => t.codti === s.codti)?.codti ?? visibles[0]?.codti);
      if (codti != null) sel.value = codti;
      sel.onchange = () => { codti = Number(sel.value); cargarCajaYSaldo(); };
    } catch {
      document.getElementById('cj-codti').outerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    }
    document.getElementById('cj-nueva-sucursal').onclick = () => {
      const cont = document.getElementById('cj-sucursal-form');
      cont.classList.toggle('oculto');
      if (cont.classList.contains('oculto')) return;
      cont.innerHTML = `
        <div class="tarjeta">
          <h2 style="margin-top:0;">Nueva sucursal</h2>
          <label class="obligatorio">Nombre</label>
          <input id="ns-nombre">
          <label>Domicilio</label>
          <input id="ns-ubicacion" placeholder="Opcional">
          <label>Teléfono</label>
          <input id="ns-telefono" inputmode="tel" placeholder="Opcional">
          <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
            <input type="checkbox" id="ns-almacen" style="width:auto;"> Es almacén o bodega (no vende al público; puede llevar su propia caja)
          </label>
          <button id="ns-guardar" class="btn btn-verde">Guardar sucursal</button>
        </div>`;
      document.getElementById('ns-guardar').onclick = async (e) => {
        const nombre = document.getElementById('ns-nombre').value.trim();
        if (!nombre) { mostrarMensaje(root, 'El nombre de la sucursal es obligatorio.', 'error'); return; }
        e.target.disabled = true;
        e.target.innerHTML = '<span class="spinner"></span> Guardando...';
        try {
          const nueva = await api('POST', '/api/tiendas', {
            nombre,
            ubicacion: document.getElementById('ns-ubicacion').value.trim() || null,
            telefono: document.getElementById('ns-telefono').value.trim() || null,
            esAlmacen: document.getElementById('ns-almacen').checked,
          });
          mostrarMensaje(root, `Sucursal "${nueva.nombre}" creada.`, 'ok');
          await cargarTiendas(nueva.codti);
          cargarCajaYSaldo();
        } catch (err) {
          mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
          e.target.disabled = false;
          e.target.textContent = 'Guardar sucursal';
        }
      };
    };
  }
  if (SUPERIOR.includes(s.rol)) {
    await cargarTiendas();
  } else {
    contTienda.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
  }
  cargarCajaYSaldo();

  document.getElementById('cj-nuevo').onclick = async () => {
    const cont = document.getElementById('cj-form');
    cont.classList.toggle('oculto');
    if (cont.classList.contains('oculto')) return;
    if (motivos.length === 0) {
      try { motivos = (await api('GET', '/api/motivos-caja')).filter(m => !m.delSistema); }
      catch { mostrarMensaje(root, 'No se pudieron cargar los motivos (sin conexión).', 'error'); return; }
    }
    cont.innerHTML = `
      <div class="tarjeta">
        <h2>Nuevo movimiento</h2>
        <label class="obligatorio">Motivo</label>
        <select id="cj-motivo">${motivos.map(m => `<option value="${m.idmotivo}">${m.tipoMov === 1 ? '+' : '−'} ${escapar(m.nombre)}</option>`).join('')}</select>
        <label class="obligatorio">Monto</label>
        <input id="cj-monto" type="number" inputmode="decimal" min="0" step="0.01">
        <label>Observaciones</label>
        <input id="cj-obs" placeholder="Opcional">
        <button id="cj-guardar" class="btn btn-verde">Registrar movimiento</button>
      </div>`;
    document.getElementById('cj-guardar').onclick = async (e) => {
      const monto = Number(document.getElementById('cj-monto').value);
      if (!monto || monto <= 0) { mostrarMensaje(root, 'Indica un monto válido.', 'error'); return; }
      e.target.disabled = true;
      try {
        await api('POST', `/api/cajas/${idCaja}/movimientos`, {
          idmotivo: Number(document.getElementById('cj-motivo').value),
          monto,
          observaciones: document.getElementById('cj-obs').value.trim() || null,
        });
        mostrarMensaje(root, 'Movimiento registrado.', 'ok');
        cont.classList.add('oculto');
        cargarSaldoYMovimientos();
      } catch (err) {
        mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
        e.target.disabled = false;
      }
    };
  };
}

// ── Descuentos automáticos ────────────────────────────────────────────────
// El sistema los aplica solo al vender (ver backend VentaService/DescuentoService); nunca los captura un
// vendedor ni un administrador a mano en el punto de venta — por eso solo se administran aquí.

const DESCUENTO_TIPO_NOMBRE = { CELULAR: 'Celulares', TABLET: 'Tablets', ACCESORIO: 'Accesorios', SERVICIO: 'Servicios' };
const DESCUENTO_DIA_NOMBRE = { LUN: 'Lunes', MAR: 'Martes', MIE: 'Miércoles', JUE: 'Jueves', VIE: 'Viernes', SAB: 'Sábado', DOM: 'Domingo' };

function descripcionDescuento(r) {
  const partes = [];
  partes.push(r.idProductoMaster != null ? 'Un solo artículo'
    : r.categoria || (r.tipoProducto ? DESCUENTO_TIPO_NOMBRE[r.tipoProducto] || r.tipoProducto : 'Todos los artículos'));
  if (r.codti) partes.push('en esta sucursal');
  if (Number(r.montoMinimo) > 0) partes.push(`desde ${formatoDinero(r.montoMinimo)}`);
  const cuando = r.aplicacion === 'DIAS_SEMANA' ? (r.diasSemana || []).map(d => DESCUENTO_DIA_NOMBRE[d] || d).join(', ')
    : r.aplicacion === 'RANGO_FECHA' ? `del ${r.fechaInicio} al ${r.fechaFin}` : 'siempre';
  return partes.join(' · ') + ' · ' + cuando;
}

async function pantallaDescuentos() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('DESCUENTOS')) { root.innerHTML = '<div class="tarjeta">Solo quien define los descuentos puede verlos.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('tags') + ' Descuentos', 'El sistema los aplica solo al cobrar; nadie los captura a mano en el punto de venta', `<button id="ds-nueva" class="btn btn-azul">${ic('plus')} Nueva regla</button>`)}
    <div id="ds-solicitudes"></div>
    <div id="ds-promo"></div>
    <div id="ds-form" class="oculto"></div>
    <div id="ds-lista"><div class="vacio">Cargando...</div></div>`;

  let tiendas = [];
  try { tiendas = await api('GET', '/api/tiendas'); } catch { tiendas = []; }

  dibujarSolicitudesDescuento(document.getElementById('ds-solicitudes'));
  dibujarPromocionEquipo(document.getElementById('ds-promo'));
  const cont = document.getElementById('ds-lista');
  const contForm = document.getElementById('ds-form');
  const cargar = async () => {
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      const reglas = await api('GET', '/api/descuentos');
      cont.innerHTML = reglas.length === 0 ? '<div class="vacio">No hay reglas de descuento.</div>' : reglas.map(r => `
        <div class="orden-item" data-id="${r.iddescuento}">
          <div class="orden-cab">
            <span class="orden-folio">${escapar(r.nombre)}</span>
            <span class="pastilla ${r.activo ? 'lista' : 'cancelada'}">${r.activo ? 'Activo' : 'Inactivo'}</span>
          </div>
          <div class="orden-equipo">${r.descuentoFijo != null ? formatoDinero(r.descuentoFijo) + ' de descuento' : Number(r.descuentoPorcentaje) + '% de descuento'}</div>
          <div class="orden-cliente">${escapar(descripcionDescuento(r))}</div>
          <div class="grupo-botones" style="margin-top:8px;">
            <button class="btn btn-gris btn-chico ds-editar" data-id="${r.iddescuento}">${ic('pencil')} Editar</button>
            <button class="btn ${r.activo ? 'btn-rojo' : 'btn-verde'} btn-chico ds-toggle" data-id="${r.iddescuento}" data-activo="${r.activo}">${r.activo ? 'Desactivar' : 'Activar'}</button>
            <button class="btn btn-gris btn-chico" onclick="navegar('#/auditoria/descuento~${r.iddescuento}')">${ic('history')} Historial</button>
          </div>
        </div>`).join('');

      cont.querySelectorAll('.ds-editar').forEach(b => b.onclick = () => {
        const r = reglas.find(x => x.iddescuento === Number(b.dataset.id));
        dibujarFormularioDescuento(contForm, tiendas, r, cargar);
      });
      cont.querySelectorAll('.ds-toggle').forEach(b => b.onclick = async () => {
        try {
          await api('PATCH', `/api/descuentos/${b.dataset.id}/activo?activo=${b.dataset.activo !== 'true'}`, undefined);
          cargar();
        } catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
      });
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  };

  document.getElementById('ds-nueva').onclick = () => dibujarFormularioDescuento(contForm, tiendas, null, cargar);
  cargar();
}

async function dibujarFormularioDescuento(cont, tiendas, regla, alGuardar) {
  cont.classList.remove('oculto');
  const editando = !!regla;
  // La categoría: una principal vale también para sus subcategorías; una subcategoría, solo para ella
  let categorias = [];
  try { categorias = await cargarCategorias(); } catch { /* sin categorías solo queda el tipo de artículo */ }
  const porId = new Map(categorias.map(x => [x.idcat, x]));
  const rutaCat = (x) => { const n = []; for (let k = x; k && n.length < 6; k = porId.get(k.idCategoriaSuperior)) n.unshift(k.nombre); return n.join(' › '); };
  const opcionesCat = categorias.map(x => ({ id: x.idcat, texto: rutaCat(x) })).sort((a, b) => a.texto.localeCompare(b.texto, 'es'));
  cont.innerHTML = `
    <div class="tarjeta">
      <h2 style="margin-top:0;">${editando ? 'Editar regla' : 'Nueva regla'}</h2>
      <label class="obligatorio">Nombre</label>
      <input id="df-nombre" maxlength="100" placeholder="Ej. Descuento de fin de semana" value="${editando ? escapar(regla.nombre) : ''}">
      ${regla?.idProductoMaster != null ? '<div class="mensaje info">Esta regla es de <strong>un solo artículo</strong> y así se queda al guardar. Para ponerla a otro, hazlo desde Precios.</div>' : ''}

      <label>Categoría</label>
      <select id="df-cat">
        <option value="">Cualquier categoría</option>
        ${opcionesCat.map(o => `<option value="${o.id}" ${editando && regla.idCategoria === o.id ? 'selected' : ''}>${escapar(o.texto)}</option>`).join('')}
      </select>
      <div class="ayuda">Una categoría principal vale también para todas sus subcategorías; una subcategoría, solo para ella.</div>

      <label>Tipo de artículo</label>
      <select id="df-tipo">
        <option value="">Todos los artículos</option>
        ${Object.entries(DESCUENTO_TIPO_NOMBRE).map(([v, n]) => `<option value="${v}" ${editando && regla.tipoProducto === v ? 'selected' : ''}>${n}</option>`).join('')}
      </select>

      <label>Sucursal</label>
      <select id="df-tienda">
        <option value="">Todas las sucursales</option>
        ${tiendas.filter(t => !t.esAlmacen).map(t => `<option value="${t.codti}" ${editando && regla.codti === t.codti ? 'selected' : ''}>${escapar(t.nombre)}</option>`).join('')}
      </select>

      <label>Monto mínimo de la venta</label>
      <input id="df-minimo" type="number" inputmode="decimal" min="0" step="0.01" placeholder="Opcional" value="${editando && regla.montoMinimo != null ? regla.montoMinimo : ''}">

      <label class="obligatorio">Descuento</label>
      <div class="segmentado">
        <button type="button" id="df-seg-fijo" class="${!editando || regla.descuentoFijo != null ? 'activo' : ''}">Monto fijo $</button>
        <button type="button" id="df-seg-porciento" class="${editando && regla.descuentoPorcentaje != null ? 'activo' : ''}">Porcentaje %</button>
      </div>
      <input id="df-valor" type="number" inputmode="decimal" min="0" step="0.01"
        value="${editando ? (regla.descuentoFijo ?? regla.descuentoPorcentaje ?? '') : ''}">

      <label>Redondear el precio final</label>
      <select id="df-redondeo">
        ${(() => {
          // por omisión un porcentaje se redondea al peso y un monto fijo no se toca
          const actual = editando && regla.redondeo != null ? Number(regla.redondeo) : (editando && regla.descuentoFijo != null ? 0 : 1);
          return [[1, 'Al peso'], [5, 'A 5 pesos'], [10, 'A 10 pesos'], [0, 'Sin redondeo']]
            .map(([v, t]) => `<option value="${v}"${v === actual ? ' selected' : ''}>${t}</option>`).join('');
        })()}
      </select>

      <label class="obligatorio">Cuándo aplica</label>
      <div class="segmentado">
        <button type="button" id="df-seg-siempre" class="${!editando || regla.aplicacion === 'SIEMPRE' ? 'activo' : ''}">Siempre</button>
        <button type="button" id="df-seg-dias" class="${editando && regla.aplicacion === 'DIAS_SEMANA' ? 'activo' : ''}">Días de la semana</button>
        <button type="button" id="df-seg-rango" class="${editando && regla.aplicacion === 'RANGO_FECHA' ? 'activo' : ''}">Rango de fechas</button>
      </div>
      <div id="df-dias" class="oculto">
        <div class="chips">
          ${Object.entries(DESCUENTO_DIA_NOMBRE).map(([v, n]) => `<button type="button" class="chip df-dia ${editando && (regla.diasSemana || []).includes(v) ? 'activo' : ''}" data-dia="${v}">${n}</button>`).join('')}
        </div>
      </div>
      <div id="df-rango" class="oculto fila">
        <div><label>Del</label><input id="df-fecha-inicio" type="date" value="${editando ? (regla.fechaInicio || '') : ''}"></div>
        <div><label>Al</label><input id="df-fecha-fin" type="date" value="${editando ? (regla.fechaFin || '') : ''}"></div>
      </div>

      <div class="grupo-botones" style="margin-top:14px;">
        <button id="df-guardar" class="btn btn-verde">Guardar</button>
        <button id="df-cancelar" class="btn btn-gris">Cancelar</button>
      </div>
    </div>`;

  // elegir una categoría ya define el tipo de artículo: el tipo solo se usa cuando no hay categoría
  const selCat = document.getElementById('df-cat'), selTipo = document.getElementById('df-tipo');
  const alternarTipo = () => { selTipo.disabled = !!selCat.value; if (selCat.value) selTipo.value = ''; };
  const deUnArticulo = regla?.idProductoMaster != null;
  selCat.onchange = alternarTipo;
  alternarTipo();
  if (deUnArticulo) { selCat.disabled = true; selTipo.disabled = true; }

  let tipoDescuento = editando && regla.descuentoPorcentaje != null ? 'porciento' : 'fijo';
  let aplicacion = editando ? regla.aplicacion : 'SIEMPRE';
  const segFijo = document.getElementById('df-seg-fijo'), segPorciento = document.getElementById('df-seg-porciento');
  segFijo.onclick = () => { tipoDescuento = 'fijo'; segFijo.classList.add('activo'); segPorciento.classList.remove('activo'); };
  segPorciento.onclick = () => { tipoDescuento = 'porciento'; segPorciento.classList.add('activo'); segFijo.classList.remove('activo'); };

  const segSiempre = document.getElementById('df-seg-siempre'), segDias = document.getElementById('df-seg-dias'), segRango = document.getElementById('df-seg-rango');
  const divDias = document.getElementById('df-dias'), divRango = document.getElementById('df-rango');
  const mostrarAplicacion = () => {
    [segSiempre, segDias, segRango].forEach(b => b.classList.remove('activo'));
    ({ SIEMPRE: segSiempre, DIAS_SEMANA: segDias, RANGO_FECHA: segRango })[aplicacion].classList.add('activo');
    divDias.classList.toggle('oculto', aplicacion !== 'DIAS_SEMANA');
    divRango.classList.toggle('oculto', aplicacion !== 'RANGO_FECHA');
  };
  segSiempre.onclick = () => { aplicacion = 'SIEMPRE'; mostrarAplicacion(); };
  segDias.onclick = () => { aplicacion = 'DIAS_SEMANA'; mostrarAplicacion(); };
  segRango.onclick = () => { aplicacion = 'RANGO_FECHA'; mostrarAplicacion(); };
  mostrarAplicacion();
  cont.querySelectorAll('.df-dia').forEach(b => b.onclick = () => b.classList.toggle('activo'));

  document.getElementById('df-cancelar').onclick = () => { cont.classList.add('oculto'); cont.innerHTML = ''; };
  document.getElementById('df-guardar').onclick = async (e) => {
    const nombre = document.getElementById('df-nombre').value.trim();
    const valor = Number(document.getElementById('df-valor').value);
    if (!nombre) { mostrarMensaje(root, 'Indica un nombre para la regla.', 'error'); return; }
    if (!valor || valor <= 0) { mostrarMensaje(root, 'Indica un descuento mayor a 0.', 'error'); return; }

    const payload = {
      nombre,
      idProductoMaster: regla?.idProductoMaster ?? null,   // sin esto, al editar se volvería de todos los artículos
      tipoProducto: document.getElementById('df-tipo').value || null,
      idCategoria: document.getElementById('df-cat').value ? Number(document.getElementById('df-cat').value) : null,
      codti: document.getElementById('df-tienda').value ? Number(document.getElementById('df-tienda').value) : null,
      montoMinimo: document.getElementById('df-minimo').value ? Number(document.getElementById('df-minimo').value) : null,
      descuentoFijo: tipoDescuento === 'fijo' ? valor : null,
      descuentoPorcentaje: tipoDescuento === 'porciento' ? valor : null,
      redondeo: Number(document.getElementById('df-redondeo').value),
      aplicacion,
      diasSemana: aplicacion === 'DIAS_SEMANA' ? [...cont.querySelectorAll('.df-dia.activo')].map(b => b.dataset.dia) : null,
      fechaInicio: aplicacion === 'RANGO_FECHA' ? document.getElementById('df-fecha-inicio').value || null : null,
      fechaFin: aplicacion === 'RANGO_FECHA' ? document.getElementById('df-fecha-fin').value || null : null,
      activo: true,
    };
    if (aplicacion === 'DIAS_SEMANA' && payload.diasSemana.length === 0) { mostrarMensaje(root, 'Elige al menos un día.', 'error'); return; }
    if (aplicacion === 'RANGO_FECHA' && (!payload.fechaInicio || !payload.fechaFin)) { mostrarMensaje(root, 'Indica ambas fechas.', 'error'); return; }

    e.target.disabled = true;
    try {
      if (editando) await api('PUT', `/api/descuentos/${regla.iddescuento}`, payload);
      else await api('POST', '/api/descuentos', payload);
      mostrarMensaje(root, 'Guardado.', 'ok');
      cont.classList.add('oculto'); cont.innerHTML = '';
      alGuardar();
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

// ── Auditoría (historial de cambios) ──────────────────────────────────────

const AUDITORIA_ENTIDAD_NOMBRE = { producto: 'Producto (esta sucursal)', 'producto-master': 'Artículo', usuario: 'Usuario', tienda: 'Sucursal', descuento: 'Regla de descuento' };
const AUDITORIA_CAMPO_NOMBRE = {
  preciopro: 'Precio de compra', preciopub: 'Precio de venta', stock: 'Stock', stockMinimo: 'Stock mínimo',
  activo: 'Activo', rezagado: 'Rezagado', publico: 'Público', codpro: 'Código',
  nombreBase: 'Nombre', marca: 'Marca', modelo: 'Modelo', especificaciones: 'Especificaciones',
  notaAdicional: 'Nota adicional', compatibilidad: 'Compatibilidad', tiempoEstimadoMin: 'Tiempo estimado (min)',
  diasGarantia: 'Días de garantía', tipo: 'Tipo', username: 'Usuario', nombreCompleto: 'Nombre completo',
  rol: 'Rol', telefono: 'Teléfono', email: 'Correo', tecnicoEncargado: 'Técnico encargado',
  sueldoBase: 'Sueldo base', nombre: 'Nombre', ubicacion: 'Ubicación', esAlmacen: 'Es almacén',
  tipoProducto: 'Tipo de artículo', idCategoria: 'Categoría', idProductoMaster: 'Artículo específico', codti: 'Sucursal',
  montoMinimo: 'Monto mínimo', redondeo: 'Redondeo del precio final', descuentoPorcentaje: 'Descuento (%)', descuentoFijo: 'Descuento ($)',
  aplicacion: 'Cuándo aplica', diasSemana: 'Días', fechaInicio: 'Desde', fechaFin: 'Hasta',
};
function auditoriaNombreCampo(c) { return AUDITORIA_CAMPO_NOMBRE[c] || c; }
function auditoriaValorCampo(campo, v) {
  if (v === null || v === undefined || v === '') return '—';
  if (typeof v === 'boolean') return v ? 'Sí' : 'No';
  if (typeof v === 'number' && /preci|costo|monto|sueldo/i.test(campo)) return formatoDinero(v);
  return String(v);
}

async function pantallaAuditoria(param) {
  const s = Sesion.obtener();
  if (!Sesion.tiene('AUDITORIA')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver el historial de cambios.</div>'; return; }
  const [entidad, id] = param.split('~');
  root.innerHTML = `
    <button class="enlace" id="au-volver" style="margin-bottom:6px;">${ic('arrow-left')} Volver</button>
    ${cabeceraPantalla(ic('history') + ' Historial de cambios', 'Quién cambió qué y cuándo')}
    <div class="ayuda" style="margin:-8px 0 14px 0;">${escapar(AUDITORIA_ENTIDAD_NOMBRE[entidad] || entidad)} · #${escapar(id)}</div>
    <div id="au-lista"><div class="vacio">Cargando...</div></div>`;
  document.getElementById('au-volver').onclick = () => history.back();

  const cont = document.getElementById('au-lista');
  try {
    const historial = await api('GET', `/api/auditoria/${encodeURIComponent(entidad)}/${encodeURIComponent(id)}`);
    if (historial.length === 0) { cont.innerHTML = '<div class="vacio">Sin historial.</div>'; return; }
    const claseTipo = { Creado: 'lista', Eliminado: 'cancelada', Modificado: 'reparacion' };
    cont.innerHTML = historial.slice().reverse().map(h => `
      <div class="orden-item">
        <div class="orden-cab">
          <span class="orden-folio">${escapar(h.tipo)}</span>
          <span class="pastilla ${claseTipo[h.tipo] || 'reparacion'}">Rev. ${h.revision}</span>
        </div>
        <div class="orden-cliente">${escapar(h.usuario)} · ${formatoFecha(h.fecha)}</div>
        ${h.cambios.length ? h.cambios.map(c => `
          <div class="detalle-fila"><span class="k">${escapar(auditoriaNombreCampo(c.campo))}</span><span class="v">${escapar(auditoriaValorCampo(c.campo, c.antes))} → ${escapar(auditoriaValorCampo(c.campo, c.despues))}</span></div>
        `).join('') : (h.sinAntecedente
            ? '<div class="ayuda">El registro ya existía cuando se activó este historial: se detectó un cambio, pero no hay una versión anterior con la que compararlo.</div>'
            : (h.tipo === 'Modificado' ? '<div class="ayuda">Sin cambios visibles en los campos que se muestran aquí.</div>' : ''))}
      </div>`).join('');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

// ── Empleados ────────────────────────────────────────────────────────────

const ROLES_STAFF = ['ROOT', 'ADMIN', 'ENCARGADO_TIENDA', 'VENDEDOR', 'TECNICO'];
const ROL_ETIQUETA = { ROOT: 'Administrador', ADMIN: 'Administrador', ENCARGADO_TIENDA: 'Encargado de tienda', VENDEDOR: 'Vendedor', TECNICO: 'Técnico' };

async function pantallaEmpleados() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('EMPLEADOS_ADMIN')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver empleados.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('briefcase') + ' Empleados', 'Personal, sucursales y roles de acceso', `<button id="em-nuevo" class="btn btn-azul">${ic('plus')} Nuevo empleado</button>`)}
    <div id="em-form" class="oculto"></div>
    <div class="kp-h">
      ${kpiH('c1', 'briefcase', '…', 'Empleados activos', 'em-k-total')}
      ${kpiH('c5', 'shield-check', '…', 'Administradores', 'em-k-admin')}
      ${kpiH('c4', 'users', '…', 'Encargados de tienda', 'em-k-enc')}
      ${kpiH('c3', 'wrench', '…', 'Vendedores y técnicos', 'em-k-vt')}
    </div>
    <div class="tarjeta iv-filtros">
      <div class="iv-filtros-fila fila-2">
        <div class="buscador buscar-ic">${ic('search')}<input id="em-buscar" placeholder="Buscar por nombre o usuario..."></div>
        <select id="em-rol" aria-label="Rol"><option value="">Todos los roles</option></select>
      </div>
      <div id="em-lista" style="margin-top:14px;"><div class="vacio">Cargando...</div></div>
    </div>`;

  const cont = document.getElementById('em-lista');
  let empleados = [];
  try {
    empleados = await api('GET', '/api/usuarios?soloActivos=true');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    return;
  }

  const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = String(v); };
  poner('em-k-total', empleados.length);
  poner('em-k-admin', empleados.filter(u => u.rol === 'ROOT' || u.rol === 'ADMIN').length);
  poner('em-k-enc', empleados.filter(u => u.rol === 'ENCARGADO_TIENDA').length);
  poner('em-k-vt', empleados.filter(u => u.rol === 'VENDEDOR' || u.rol === 'TECNICO').length);
  const selRol = document.getElementById('em-rol');
  [...new Set(empleados.map(u => u.rol))].forEach(r => selRol.insertAdjacentHTML('beforeend', `<option value="${escapar(r)}">${escapar(ROL_ETIQUETA[r] || r)}</option>`));

  const dibujar = () => {
    const q = quitarAcentos(document.getElementById('em-buscar').value.trim()).toLowerCase();
    const rol = selRol.value;
    const lista = empleados.filter(u => (!rol || u.rol === rol) && (!q || quitarAcentos(`${u.nombreCompleto || ''} ${u.username || ''}`).toLowerCase().includes(q)));
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">No hay empleados que coincidan.</div>'; return; }
    cont.innerHTML = `
      <div class="tabla-cont"><table class="tabla">
        <thead><tr><th>Nombre</th><th>Usuario</th><th>Sucursal</th><th>Rol</th><th>Notas</th></tr></thead>
        <tbody>${lista.map(u => `
          <tr data-id="${u.idusuario}">
            <td class="tabla-nombre">${escapar(u.nombreCompleto)}</td><td>@${escapar(u.username)}</td><td>${escapar(u.nombreTienda || 'Sin sucursal')}</td>
            <td><span class="pastilla recibida">${escapar(ROL_ETIQUETA[u.rol] || u.rol)}</span></td>
            <td>${u.tecnicoEncargado ? 'Técnico encargado' : ''}</td>
          </tr>`).join('')}</tbody>
      </table></div>
      <div class="inv-tarjetas">${lista.map(u => `
        <div class="orden-item" data-id="${u.idusuario}">
          <div class="orden-cab"><span class="orden-folio">${escapar(u.nombreCompleto)}</span><span class="pastilla recibida">${escapar(ROL_ETIQUETA[u.rol] || u.rol)}</span></div>
          <div class="orden-cliente">@${escapar(u.username)} · ${escapar(u.nombreTienda || 'Sin sucursal')}${u.tecnicoEncargado ? ' · Técnico encargado' : ''}</div>
        </div>`).join('')}</div>`;
    cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/empleado/' + el.dataset.id));
  };
  dibujar();
  document.getElementById('em-buscar').addEventListener('input', dibujar);
  selRol.addEventListener('change', dibujar);

  document.getElementById('em-nuevo').onclick = () => {
    const cont2 = document.getElementById('em-form');
    cont2.classList.toggle('oculto');
    if (!cont2.classList.contains('oculto')) dibujarFormularioEmpleado(cont2, null, () => { navegar('#/empleados'); render(); });
  };
}

async function dibujarFormularioEmpleado(cont, empleado, alGuardar) {
  cont.innerHTML = `
    <div class="tarjeta">
      <h2>${empleado ? 'Editar empleado' : 'Nuevo empleado'}</h2>
      ${!empleado ? `
      <label class="obligatorio">Usuario</label>
      <input id="ef-username" autocapitalize="off">
      <label class="obligatorio">Contraseña</label>
      <input id="ef-password" type="password">` : `
      <label>Nueva contraseña</label>
      <input id="ef-password" type="password" placeholder="Déjalo en blanco para no cambiarla">`}
      <label class="obligatorio">Nombre completo</label>
      <input id="ef-nombre" value="${escapar(empleado?.nombreCompleto || '')}">
      <label class="obligatorio">Rol</label>
      <select id="ef-rol">${ROLES_STAFF.map(r => `<option value="${r}" ${empleado?.rol === r ? 'selected' : ''}>${ROL_ETIQUETA[r]}</option>`).join('')}</select>
      <div class="ayuda" id="ef-tienda-nota"></div>
      <div id="ef-tecnico-cont" class="oculto">
        <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
          <input type="checkbox" id="ef-tec-encargado" style="width:auto;" ${empleado?.tecnicoEncargado ? 'checked' : ''}> Técnico encargado
        </label>
      </div>
      <label>Teléfono</label>
      <input id="ef-tel" inputmode="tel" value="${escapar(empleado?.telefono || '')}">
      <label>Correo</label>
      <input id="ef-correo" type="email" value="${escapar(empleado?.email || '')}">
      <label>Sueldo base</label>
      <input id="ef-sueldo" type="number" inputmode="decimal" step="0.01" value="${empleado?.sueldoBase ?? ''}">
      <label>Fecha de ingreso</label>
      <input id="ef-fecha-ingreso" type="date" value="${empleado?.fechaIngreso || ''}">
      <button id="ef-guardar" class="btn btn-verde">Guardar</button>
    </div>`;

  const selRol = document.getElementById('ef-rol');
  const contTec = document.getElementById('ef-tecnico-cont');
  // El empleado ya no trae tienda: al encargado lo designa la tienda (Configuración › Sucursales en JSystem), los técnicos trabajan en el taller
  // y los vendedores y administradores trabajan en la sucursal que elijan al entrar
  const actualizarTec = () => {
    contTec.classList.toggle('oculto', selRol.value !== 'TECNICO');
    document.getElementById('ef-tienda-nota').textContent = selRol.value === 'ENCARGADO_TIENDA'
      ? 'Su tienda se designa en Configuración › Sucursales (JSystem): ahí se elige quién es el encargado actual.'
      : selRol.value === 'TECNICO' ? 'Trabaja en el taller (se marca en Configuración › Sucursales de JSystem).'
      : 'No tiene tienda fija: trabaja en la sucursal que elige al entrar.';
  };
  selRol.onchange = actualizarTec;
  actualizarTec();

  document.getElementById('ef-guardar').onclick = async (e) => {
    const nombreCompleto = document.getElementById('ef-nombre').value.trim();
    if (!nombreCompleto) { mostrarMensaje(root, 'El nombre es obligatorio.', 'error'); return; }

    const payload = {
      nombreCompleto,
      rol: selRol.value,
      tecnicoEncargado: selRol.value === 'TECNICO' ? document.getElementById('ef-tec-encargado').checked : null,
      telefono: document.getElementById('ef-tel').value.trim() || null,
      email: document.getElementById('ef-correo').value.trim() || null,
      sueldoBase: Number(document.getElementById('ef-sueldo').value) || null,
      fechaIngreso: document.getElementById('ef-fecha-ingreso').value || null,
    };
    const password = document.getElementById('ef-password').value;
    if (!empleado) {
      const username = document.getElementById('ef-username').value.trim();
      if (!username || !password) { mostrarMensaje(root, 'Usuario y contraseña son obligatorios.', 'error'); return; }
      payload.username = username;
      payload.password = password;
    } else if (password) {
      payload.password = password;
    }

    e.target.disabled = true;
    try {
      if (empleado) await api('PUT', '/api/usuarios/' + empleado.idusuario, payload);
      else await api('POST', '/api/usuarios', payload);
      alGuardar();
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión: esta acción necesita conexión con el servidor.' : err.message, 'error');
      e.target.disabled = false;
    }
  };
}

async function pantallaEmpleadoDetalle(id) {
  const s = Sesion.obtener();
  if (!Sesion.tiene('EMPLEADOS_ADMIN')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver empleados.</div>'; return; }
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let u;
  try {
    u = await api('GET', '/api/usuarios/' + id);
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/empleados')">Ir a empleados</button></div>`;
    return;
  }

  root.innerHTML = `
    ${cabeceraPantalla(escapar(u.nombreCompleto), '@' + escapar(u.username))}
    <div class="tarjeta">
      <span class="pastilla recibida">${escapar(ROL_ETIQUETA[u.rol] || u.rol)}</span>
      <div class="detalle-fila"><span class="k">Usuario</span><span class="v">@${escapar(u.username)}</span></div>
      <div class="detalle-fila"><span class="k">Sucursal</span><span class="v">${escapar(u.nombreTienda || '—')}</span></div>
      ${u.rol === 'TECNICO' ? `<div class="detalle-fila"><span class="k">Técnico encargado</span><span class="v">${u.tecnicoEncargado ? 'Sí' : 'No'}</span></div>` : ''}
      <div class="detalle-fila"><span class="k">Teléfono</span><span class="v">${escapar(u.telefono || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Correo</span><span class="v">${escapar(u.email || '—')}</span></div>
      <div class="detalle-fila"><span class="k">Sueldo base</span><span class="v">${formatoDinero(u.sueldoBase)}</span></div>
      <div class="detalle-fila"><span class="k">Fecha de ingreso</span><span class="v">${u.fechaIngreso || '—'}</span></div>
      <div class="detalle-fila"><span class="k">De alta desde</span><span class="v">${formatoFecha(u.fechaAlta)}</span></div>
    </div>
    <div id="ed-form"></div>
    <div class="grupo-botones">
      <button id="ed-editar" class="btn btn-azul">${ic('pencil')} Editar</button>
      <button id="ed-desactivar" class="btn btn-rojo">${ic('trash-2')} Desactivar</button>
      <button class="btn btn-gris" onclick="navegar('#/auditoria/usuario~${id}')">${ic('history')} Historial</button>
    </div>
    ${u.idempleado != null ? `
    <div class="tarjeta">
      <h2 style="margin-top:0;">${ic('banknote')} Préstamo</h2>
      <div id="ed-prestamo"><div class="vacio">Cargando...</div></div>
    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">${ic('calendar')} Descansos</h2>
      <div id="ed-saldo"><div class="vacio">Cargando...</div></div>
      <div id="ed-descansos" style="margin-top:10px;"><div class="vacio">Cargando...</div></div>
      <button id="ed-nuevo-descanso" class="btn btn-gris btn-chico" style="margin-top:8px;">+ Registrar descanso</button>
    </div>` : ''}`;

  document.getElementById('ed-editar').onclick = () => dibujarFormularioEmpleado(document.getElementById('ed-form'), u, () => pantallaEmpleadoDetalle(id));
  document.getElementById('ed-desactivar').onclick = async () => {
    if (!confirm('¿Desactivar a ' + u.nombreCompleto + '? Ya no podrá iniciar sesión.')) return;
    try { await api('DELETE', '/api/usuarios/' + id); navegar('#/empleados'); }
    catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
  };

  if (u.idempleado != null) {
    cargarPrestamoEmpleado(u.idempleado);
    cargarSaldoEmpleado(u.idempleado);
    cargarDescansosEmpleado(u.idempleado);
    document.getElementById('ed-nuevo-descanso').onclick = async () => {
      const fecha = prompt('Fecha del descanso (AAAA-MM-DD):', fechaISOCorta(new Date()));
      if (!fecha) return;
      try {
        await api('POST', `/api/descansos-empleado?idempleado=${u.idempleado}&fecha=${fecha}`, undefined);
        cargarDescansosEmpleado(u.idempleado);
      } catch (err) { alert(err.message || 'No se pudo registrar.'); }
    };
  }
}

async function cargarPrestamoEmpleado(idempleado) {
  const cont = document.getElementById('ed-prestamo');
  try {
    const lista = await api('GET', `/api/prestamos-empleado/empleado/${idempleado}`);
    const activo = lista.find(p => p.estado === 0);
    cont.innerHTML = `
      ${activo ? `
        <div class="detalle-fila"><span class="k">Saldo pendiente</span><span class="v">${formatoDinero(activo.saldoPendiente)} de ${formatoDinero(activo.montoOriginal)}</span></div>
        ${activo.observaciones ? `<div class="ayuda">${escapar(activo.observaciones)}</div>` : ''}`
        : '<div class="vacio">Sin préstamo activo.</div>'}
      <div id="ed-prestamo-form" style="margin-top:8px;"></div>
      ${!activo ? `<button id="ed-otorgar-prestamo" class="btn btn-gris btn-chico">+ Otorgar préstamo</button>` : ''}`;
    if (!activo) {
      document.getElementById('ed-otorgar-prestamo').onclick = () => {
        const s = Sesion.obtener();
        const formEl = document.getElementById('ed-prestamo-form');
        formEl.innerHTML = `
          <input id="ep-monto" type="number" step="0.01" placeholder="Monto">
          <input id="ep-obs" placeholder="Motivo (opcional)">
          <div id="ep-tienda" style="margin-top:6px;"></div>
          <div id="ep-caja" style="margin-top:6px;"></div>
          <button id="ep-guardar" class="btn btn-verde btn-chico" style="margin-top:6px;">Guardar</button>`;
        let idCajaElegida = null;
        const cargarCajas = async (codti) => {
          const cajas = await api('GET', `/api/cajas/tienda/${codti}`);
          const cajaSel = document.getElementById('ep-caja');
          if (cajas.length === 0) { cajaSel.innerHTML = '<div class="mensaje info">Esta sucursal no tiene caja.</div>'; idCajaElegida = null; return; }
          cajaSel.innerHTML = `<select id="ep-idcaja">${cajas.map(c => `<option value="${c.idCaja}">${escapar(c.nombreCaja)}</option>`).join('')}</select>`;
          idCajaElegida = cajas.find(c => c.esCajaPrincipal)?.idCaja ?? cajas[0].idCaja;
          document.getElementById('ep-idcaja').onchange = (e) => { idCajaElegida = Number(e.target.value); };
        };
        dibujarSelectorSucursal(document.getElementById('ep-tienda'), s, cargarCajas).then(c => { if (c != null) cargarCajas(c); });
        document.getElementById('ep-guardar').onclick = async () => {
          const monto = document.getElementById('ep-monto').value;
          if (!monto || idCajaElegida == null) return alert('Indica el monto y la caja.');
          try {
            const obs = document.getElementById('ep-obs').value.trim();
            await api('POST', `/api/prestamos-empleado?idempleado=${idempleado}&monto=${monto}&idCaja=${idCajaElegida}${obs ? '&observaciones=' + encodeURIComponent(obs) : ''}`, undefined);
            cargarPrestamoEmpleado(idempleado);
          } catch (err) { alert(err.message || 'No se pudo otorgar.'); }
        };
      };
    }
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

/** Saldo semi-automático de descansos: categoría, saldo actual y (si se puede) controles para fijarlo/ajustarlo. */
async function cargarSaldoEmpleado(idempleado) {
  const s = Sesion.obtener();
  const esAdmin = SUPERIOR.includes(s.rol);
  const cont = document.getElementById('ed-saldo');
  try {
    const saldo = await api('GET', `/api/descansos-empleado/${idempleado}/saldo`);
    cont.innerHTML = `
      <div class="detalle-fila"><span class="k">Categoría</span><span class="v">${escapar(saldo.categoriaDisplay)}</span></div>
      <div class="detalle-fila">
        <span class="k">Saldo acumulado</span>
        <span class="v">${saldo.saldoActual} día(s) de máx. ${saldo.maximo}
          ${saldo.excedeMaximo ? ' <span class="pastilla error">' + ic('triangle-alert') + ' Excede el máximo</span>' : ''}</span>
      </div>
      ${saldo.configurado ? `<div class="ayuda">Desde ${saldo.fechaCorte}: ${saldo.saldoInicial} inicial + ${saldo.diasGanados} ganados − ${saldo.diasTomados} tomados${saldo.ajustesTotal !== 0 ? (saldo.ajustesTotal > 0 ? ' + ' : ' − ') + Math.abs(saldo.ajustesTotal) + ' de ajustes' : ''}.</div>`
        : '<div class="ayuda">Sin saldo inicial configurado (se toma como 0 desde su ingreso).</div>'}
      ${saldo.sugerenciaVacaciones && esAdmin ? `
      <div class="mensaje info" style="margin-top:8px; display:flex; align-items:center; justify-content:space-between; gap:8px; flex-wrap:wrap;">
        <span>${ic('calendar')} Por su ${saldo.sugerenciaVacaciones.anios}.º aniversario le tocan ${saldo.sugerenciaVacaciones.dias} días de vacaciones de ley.</span>
        <button id="ed-aplicar-vacaciones" class="btn btn-verde btn-chico">Registrar</button>
      </div>` : ''}
      <div id="ed-saldo-ajustes" style="margin-top:6px;"></div>
      ${esAdmin ? `
      <div class="grupo-botones" style="margin-top:8px;">
        <button id="ed-fijar-saldo" class="btn btn-gris btn-chico">${saldo.configurado ? 'Corregir saldo inicial' : 'Fijar saldo inicial'}</button>
        <button id="ed-registrar-ajuste" class="btn btn-gris btn-chico">+ Ajuste (vacaciones, salud...)</button>
        <button id="ed-ver-ajustes" class="btn btn-gris btn-chico">Ver ajustes</button>
      </div>
      <div id="ed-saldo-form" style="margin-top:8px;"></div>` : ''}`;

    if (esAdmin) {
      document.getElementById('ed-fijar-saldo').onclick = () => {
        const formEl = document.getElementById('ed-saldo-form');
        formEl.innerHTML = `
          <div class="fila">
            <div><label>Días acumulados actualmente</label><input id="es-saldo" type="number" step="1" value="${saldo.saldoInicial}"></div>
            <div><label>A partir de qué fecha</label><input id="es-corte" type="date" value="${saldo.fechaCorte}"></div>
          </div>
          <button id="es-guardar" class="btn btn-verde btn-chico" style="margin-top:6px;">Guardar</button>`;
        document.getElementById('es-guardar').onclick = async () => {
          const si = document.getElementById('es-saldo').value;
          const corte = document.getElementById('es-corte').value;
          if (si === '' || !corte) return alert('Indica los días acumulados y la fecha.');
          try {
            await api('POST', `/api/descansos-empleado/${idempleado}/saldo-inicial?saldoInicial=${si}&fechaCorte=${corte}`, undefined);
            cargarSaldoEmpleado(idempleado);
          } catch (err) { alert(err.message || 'No se pudo guardar.'); }
        };
      };
      document.getElementById('ed-registrar-ajuste').onclick = () => {
        const formEl = document.getElementById('ed-saldo-form');
        formEl.innerHTML = `
          <div class="fila">
            <div><label>Días (negativo para restar)</label><input id="ea-dias" type="number" step="1"></div>
            <div><label>Motivo</label><input id="ea-motivo" placeholder="Vacaciones por 1 año, salud, corrección..."></div>
          </div>
          <button id="ea-guardar" class="btn btn-verde btn-chico" style="margin-top:6px;">Guardar</button>`;
        document.getElementById('ea-guardar').onclick = async () => {
          const dias = document.getElementById('ea-dias').value;
          const motivo = document.getElementById('ea-motivo').value.trim();
          if (!dias || !motivo) return alert('Indica los días y el motivo.');
          try {
            await api('POST', `/api/descansos-empleado/${idempleado}/ajustes?dias=${dias}&motivo=${encodeURIComponent(motivo)}`, undefined);
            cargarSaldoEmpleado(idempleado);
          } catch (err) { alert(err.message || 'No se pudo registrar.'); }
        };
      };
      document.getElementById('ed-ver-ajustes').onclick = async () => {
        const histCont = document.getElementById('ed-saldo-ajustes');
        histCont.innerHTML = '<div class="vacio">Cargando...</div>';
        try {
          const ajustes = await api('GET', `/api/descansos-empleado/${idempleado}/ajustes`);
          histCont.innerHTML = ajustes.length === 0 ? '<div class="vacio">Sin ajustes registrados.</div>' : ajustes.map(a => `
            <div class="ayuda" style="margin-top:4px;">${a.fecha}: ${a.dias > 0 ? '+' : ''}${a.dias} día(s) — ${escapar(a.motivo)}${a.registradoPor ? ' (' + escapar(a.registradoPor) + ')' : ''}</div>`).join('');
        } catch (err) { histCont.innerHTML = `<div class="mensaje error">${escapar(err.message || 'No se pudo cargar.')}</div>`; }
      };
      const btnAplicarVacaciones = document.getElementById('ed-aplicar-vacaciones');
      if (btnAplicarVacaciones) {
        btnAplicarVacaciones.onclick = async () => {
          btnAplicarVacaciones.disabled = true;
          try {
            const { dias, motivo } = saldo.sugerenciaVacaciones;
            await api('POST', `/api/descansos-empleado/${idempleado}/ajustes?dias=${dias}&motivo=${encodeURIComponent(motivo)}`, undefined);
            cargarSaldoEmpleado(idempleado);
          } catch (err) { alert(err.message || 'No se pudo registrar.'); btnAplicarVacaciones.disabled = false; }
        };
      }
    }
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function cargarDescansosEmpleado(idempleado) {
  const cont = document.getElementById('ed-descansos');
  try {
    const hoy = new Date();
    const desdeD = new Date(hoy); desdeD.setFullYear(desdeD.getFullYear() - 1);
    const hastaD = new Date(hoy); hastaD.setMonth(hastaD.getMonth() + 1);
    const lista = await api('GET', `/api/descansos-empleado/empleado/${idempleado}?desde=${fechaISOCorta(desdeD)}&hasta=${fechaISOCorta(hastaD)}`);
    cont.innerHTML = `
      <div class="ayuda" style="margin-bottom:6px;">${lista.length} descanso(s) en el último año.</div>
      ${lista.length === 0 ? '<div class="vacio">Sin descansos registrados.</div>' : lista.slice(0, 10).map(d => `
      <div class="detalle-fila">
        <span class="k">${d.fecha}${d.observaciones ? ' — ' + escapar(d.observaciones) : ''}</span>
        <span class="v"><button class="btn-icono ed-del-descanso" data-id="${d.iddescanso}">${ic('x')}</button></span>
      </div>`).join('')}
      ${lista.length > 10 ? '<div class="ayuda" style="margin-top:6px;">Mostrando los 10 más recientes.</div>' : ''}`;
    document.querySelectorAll('.ed-del-descanso').forEach(btn => {
      btn.onclick = async () => {
        try {
          await api('DELETE', `/api/descansos-empleado/${btn.dataset.id}`, undefined);
          cargarDescansosEmpleado(idempleado);
        } catch (err) { alert(err.message || 'No se pudo quitar.'); }
      };
    });
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

/** Control de descansos de toda una sucursal: cuántos días tomó cada empleado en el rango elegido. */
async function pantallaDescansos() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('DESCANSOS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver esta sección.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('calendar') + ' Descansos', 'Descansos y vacaciones del personal')}
    <div id="ds-tienda"></div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Saldo por empleado</h2>
      <div id="ds-saldos"><div class="vacio">Cargando...</div></div>
    </div>
    <div class="fila">
      <div><label>Desde</label><input type="date" id="ds-desde"></div>
      <div><label>Hasta</label><input type="date" id="ds-hasta"></div>
    </div>
    <button id="ds-buscar" class="btn btn-azul btn-chico" style="margin-top:8px;">${ic('search')} Buscar</button>
    <div id="ds-cuerpo" style="margin-top:10px;"><div class="vacio">Cargando...</div></div>`;

  const hoy = new Date();
  const inicioMes = new Date(hoy.getFullYear(), hoy.getMonth(), 1);
  const finMes = new Date(hoy.getFullYear(), hoy.getMonth() + 1, 0);
  document.getElementById('ds-desde').value = fechaISOCorta(inicioMes);
  document.getElementById('ds-hasta').value = fechaISOCorta(finMes);

  let codti = await dibujarSelectorSucursal(document.getElementById('ds-tienda'), s, (c) => { codti = c; cargarDescansosTienda(codti); cargarReporteSaldos(codti); });
  document.getElementById('ds-buscar').onclick = () => cargarDescansosTienda(codti);
  if (codti != null) { cargarDescansosTienda(codti); cargarReporteSaldos(codti); }
}

async function cargarReporteSaldos(codti) {
  const cont = document.getElementById('ds-saldos');
  cont.innerHTML = '<div class="vacio">Cargando...</div>';
  try {
    const lista = await api('GET', `/api/descansos-empleado/reporte?codti=${codti}`);
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">Sin empleados activos en esta sucursal.</div>'; return; }
    cont.innerHTML = lista.map(r => `
      <div class="detalle-fila">
        <span class="k">${escapar(r.nombreEmpleado)} <span class="ayuda">(${escapar(r.categoriaDisplay)})</span>
          ${r.sugerenciaVacaciones ? ' <span class="pastilla por-tomar">' + ic('calendar') + ' Vacaciones de ley pendientes</span>' : ''}</span>
        <span class="v">${r.saldoActual} de máx. ${r.maximo}
          ${r.excedeMaximo ? ' <span class="pastilla error">' + ic('triangle-alert') + ' Excede</span>' : ''}</span>
      </div>`).join('');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

// ── Comisiones ───────────────────────────────────────────────────────────

/** Comisión mensual de encargado (2% de lo que él vendió y ya se cobró en su tienda, sin PayJoy) y comisión PayJoy (por equipo, quien lo venda). */
async function pantallaComisiones() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('NOMINA')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar las comisiones.</div>'; return; }

  const hoy = new Date();
  const mesActual = `${hoy.getFullYear()}-${String(hoy.getMonth() + 1).padStart(2, '0')}`;

  root.innerHTML = `
    ${cabeceraPantalla(ic('percent') + ' Comisiones', 'Comisiones por ventas del período')}
    <div class="tarjeta">
      <label>Mes</label>
      <input type="month" id="cm-mes" value="${mesActual}">
      <button id="cm-ver-config" class="btn btn-gris btn-chico" style="margin-top:8px;">${ic('settings')} Tasas</button>
      <div id="cm-config" class="oculto" style="margin-top:8px;"></div>
    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Encargados (mensual)</h2>
      <div id="cm-encargados"><div class="vacio">Cargando...</div></div>
    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">PayJoy (por equipo)</h2>
      <div id="cm-payjoy"><div class="vacio">Cargando...</div></div>
    </div>`;

  const selMes = document.getElementById('cm-mes');
  selMes.onchange = () => cargarComisiones(selMes.value);
  cargarComisiones(mesActual);

  document.getElementById('cm-ver-config').onclick = async () => {
    const cont = document.getElementById('cm-config');
    cont.classList.toggle('oculto');
    if (cont.classList.contains('oculto') || cont.innerHTML) return;
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      const c = await api('GET', '/api/comisiones/config');
      cont.innerHTML = `
        <label>% mensual de encargado</label>
        <input id="cc-tasa-encargado" type="number" step="0.01" value="${c.tasaEncargadoMensual}">
        <label>PayJoy: precio umbral</label>
        <input id="cc-umbral" type="number" step="0.01" value="${c.payjoyUmbral}">
        <label>% PayJoy bajo el umbral</label>
        <input id="cc-tasa-baja" type="number" step="0.01" value="${c.payjoyTasaBaja}">
        <label>% PayJoy en el umbral o más</label>
        <input id="cc-tasa-alta" type="number" step="0.01" value="${c.payjoyTasaAlta}">
        <button id="cc-guardar" class="btn btn-verde btn-chico" style="margin-top:6px;">Guardar</button>`;
      document.getElementById('cc-guardar').onclick = async () => {
        try {
          await api('PUT', '/api/comisiones/config', {
            tasaEncargadoMensual: Number(document.getElementById('cc-tasa-encargado').value),
            payjoyUmbral: Number(document.getElementById('cc-umbral').value),
            payjoyTasaBaja: Number(document.getElementById('cc-tasa-baja').value),
            payjoyTasaAlta: Number(document.getElementById('cc-tasa-alta').value),
          });
          mostrarMensaje(root, 'Tasas actualizadas.', 'ok');
        } catch (err) { alert(err.message || 'No se pudo guardar.'); }
      };
    } catch (err) { cont.innerHTML = `<div class="mensaje error">${escapar(err.message || 'No se pudo cargar.')}</div>`; }
  };
}

async function cargarComisiones(mes) {
  const [anio, m] = mes.split('-').map(Number);
  cargarListaComisiones('encargados', anio, m, document.getElementById('cm-encargados'));
  cargarListaComisiones('payjoy', anio, m, document.getElementById('cm-payjoy'));
}

async function cargarListaComisiones(tipo, anio, mes, cont) {
  cont.innerHTML = '<div class="vacio">Cargando...</div>';
  try {
    const lista = await api('GET', `/api/comisiones/${tipo}?anio=${anio}&mes=${mes}`);
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">Sin datos para este mes.</div>'; return; }
    cont.innerHTML = lista.map((c, i) => `
      <div class="detalle-fila">
        <span class="k">${escapar(c.nombreEmpleado)}${c.nombreTienda ? ' <span class="ayuda">(' + escapar(c.nombreTienda) + ')</span>' : ''}
          <div class="ayuda">${tipo === 'encargados' ? 'Vendido y cobrado por él' : 'Venta base'}: ${formatoDinero(c.ventaBase)}</div></span>
        <span class="v">${formatoDinero(c.comision)}
          ${c.pagada
            ? ' <span class="pastilla lista">' + ic('circle-check') + ' Pagada ' + (c.fechaPago || '') + '</span>'
            : ` <button class="btn btn-verde btn-dinero btn-chico cm-pagar" data-idx="${i}">Marcar pagada</button>`}</span>
      </div>`).join('');
    cont.querySelectorAll('.cm-pagar').forEach(btn => {
      btn.onclick = async () => {
        const c = lista[Number(btn.dataset.idx)];
        if (!confirm(`¿Marcar como pagada la comisión de ${c.nombreEmpleado} (${formatoDinero(c.comision)})? Ya no se recalculará.`)) return;
        try {
          await api('POST', `/api/comisiones/${tipo}/${c.idempleado}/pagar?anio=${anio}&mes=${mes}`, undefined);
          cargarListaComisiones(tipo, anio, mes, cont);
        } catch (err) { alert(err.message || 'No se pudo marcar como pagada.'); }
      };
    });
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

async function cargarDescansosTienda(codti) {
  const cont = document.getElementById('ds-cuerpo');
  cont.innerHTML = '<div class="vacio">Cargando...</div>';
  try {
    const desde = document.getElementById('ds-desde').value;
    const hasta = document.getElementById('ds-hasta').value;
    const qs = new URLSearchParams();
    if (desde) qs.set('desde', desde);
    if (hasta) qs.set('hasta', hasta);
    const lista = await api('GET', `/api/descansos-empleado/tienda/${codti}?${qs.toString()}`);
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">Sin descansos registrados en ese rango.</div>'; return; }

    const porEmpleado = new Map();
    lista.forEach(d => {
      if (!porEmpleado.has(d.idempleado)) porEmpleado.set(d.idempleado, { nombre: d.nombreEmpleado, fechas: [] });
      porEmpleado.get(d.idempleado).fechas.push(d);
    });
    const grupos = Array.from(porEmpleado.values()).sort((a, b) => b.fechas.length - a.fechas.length);
    cont.innerHTML = grupos.map(g => `
      <div class="tarjeta">
        <div class="detalle-fila">
          <span class="k">${escapar(g.nombre)}</span>
          <span class="v">${g.fechas.length} día(s)</span>
        </div>
        ${g.fechas.sort((a, b) => a.fecha < b.fecha ? 1 : -1).map(d => `
        <div class="ayuda" style="margin-top:4px;">${d.fecha}${d.observaciones ? ' — ' + escapar(d.observaciones) : ''}</div>`).join('')}
      </div>`).join('');
  } catch (err) {
    cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
  }
}

// ── Punto de venta ───────────────────────────────────────────────────────
// Solo en línea (si no hay servidor, usa JSystem en la tienda). Sin pago Mixto — para eso, JSystem.

// ── Búsqueda de productos del POS ─────────────────────────────

function quitarAcentos(t) { return t.normalize('NFD').replace(/[̀-ͯ]/g, ''); }

/** Texto en minúsculas y sin acentos con lo que se puede buscar de un producto (se calcula una vez por producto). */
function textoBusqueda(p) {
  if (p._t === undefined) {
    p._t = quitarAcentos(`${p.nombreProductoMaster || ''} ${p.codpro || ''} ${p.marca || ''} ${p.modelo || ''} ${p.nombreCategoria || ''} ${p.categoriaPrincipal || ''} ${p.subcategoria1 || ''} ${p.subcategoria2 || ''} ` +
      `${p.color?.nombre || ''} ${p.proveedor?.nombreCorto || ''} ${(p.imeisDisponibles || []).map(u => u.imei).join(' ')}`).toLowerCase();
  }
  return p._t;
}
/** Todas las palabras escritas deben aparecer (en cualquier orden): "protector a17" encuentra "Protector Antigolpe Samsung A17". */
function filtrarProductos(productos, q) {
  const terminos = quitarAcentos(q).toLowerCase().split(/\s+/).filter(Boolean);
  if (terminos.length === 0) return productos;
  return productos.filter(p => { const t = textoBusqueda(p); return terminos.every(x => t.includes(x)); });
}

// El punto de venta (catálogo, carrito, cobro) vive en js/pos.js.

function dibujarSelectorClientePOS(cont, alSeleccionar) {
  const s = Sesion.obtener();
  const puedeRegistrar = Sesion.tiene('CLIENTE_EDITAR');
  cont.innerHTML = `
    <label>Teléfono</label>
    <div class="fila">
      <input id="pv-cli-tel" inputmode="tel" placeholder="10 dígitos">
      <button id="pv-cli-buscar" class="btn btn-azul btn-chico" style="flex:0 0 auto;">Buscar</button>
    </div>
    <div id="pv-cli-resultado" class="ayuda"></div>
    <div id="pv-cli-nuevo-cont" class="oculto">
      ${puedeRegistrar ? `
        <label class="obligatorio">Nombre del cliente nuevo</label>
        <div class="fila">
          <input id="pv-cli-nombre">
          <button id="pv-cli-registrar" class="btn btn-verde btn-chico" style="flex:0 0 auto;">Registrar</button>
        </div>
      ` : `<div class="ayuda">No tienes permiso para registrar clientes nuevos. Pide a un encargado que lo registre primero, o continúa la venta sin cliente.</div>`}
    </div>`;
  document.getElementById('pv-cli-buscar').onclick = async () => {
    const tel = document.getElementById('pv-cli-tel').value.trim();
    const out = document.getElementById('pv-cli-resultado');
    const contNuevo = document.getElementById('pv-cli-nuevo-cont');
    if (!tel) return;
    out.textContent = 'Buscando...';
    try {
      const c = await api('GET', '/api/clientes/telefono/' + encodeURIComponent(tel));
      out.innerHTML = `${ic('circle-check')} <strong>${escapar(c.nombreCompleto)}</strong>`;
      contNuevo.classList.add('oculto');
      alSeleccionar({ idcliente: c.idcliente });
    } catch {
      out.innerHTML = ic('triangle-alert') + ' No se encontró.';
      contNuevo.classList.remove('oculto');
      alSeleccionar(null);
      const btnRegistrar = document.getElementById('pv-cli-registrar');
      if (btnRegistrar) {
        btnRegistrar.onclick = async () => {
          const nombre = document.getElementById('pv-cli-nombre').value.trim();
          if (!nombre) return;
          btnRegistrar.disabled = true;
          try {
            const nuevo = await api('POST', '/api/clientes', { nombreCompleto: nombre, telefono: tel });
            out.innerHTML = `${ic('circle-check')} <strong>${escapar(nuevo.nombreCompleto)}</strong> (registrado)`;
            contNuevo.classList.add('oculto');
            alSeleccionar({ idcliente: nuevo.idcliente });
          } catch (err) {
            out.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
            btnRegistrar.disabled = false;
          }
        };
      }
    }
  };
}

// ── Devoluciones ─────────────────────────────────────────────────────────
// Reembolso (se devuelve el dinero) o Cambio (el cliente se lleva otro producto de igual o mayor valor y paga la diferencia).

function pastillaDevolucion(estadoDisplay) {
  const claves = { 'Pendiente': 'pendiente', 'Procesada': 'lista', 'Rechazada': 'cancelada' };
  return `<span class="pastilla ${claves[estadoDisplay] || 'pendiente'}">${escapar(estadoDisplay)}</span>`;
}

async function pantallaDevoluciones() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('DEVOLUCION_SOLICITAR')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver devoluciones.</div>'; return; }

  root.innerHTML = `
    ${cabeceraPantalla(ic('undo-2') + ' Devoluciones', 'Reembolsos y cambios de productos vendidos (plazo de 15 días)')}
    <div class="kp-h" id="dv-kpis">
      ${kpiH('c4', 'clock', '…', 'Pendientes de aprobar', 'dv-k-pend')}
      ${kpiH('c3', 'circle-check', '…', 'Procesadas', 'dv-k-proc')}
      ${kpiH('c1', 'undo-2', '…', 'Monto devuelto (procesadas)', 'dv-k-monto')}
      ${kpiH('c6', 'circle-x', '…', 'Rechazadas', 'dv-k-rech')}
    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Solicitar devolución</h2>
      <label class="obligatorio">ID de venta</label>
      <div class="fila">
        <input id="dv-idventa" type="number" inputmode="numeric" placeholder="Ej. 51">
        <button id="dv-consultar" class="btn btn-azul btn-chico" style="flex:0 0 auto;">Consultar</button>
      </div>
      <div id="dv-consulta-resultado"></div>
      <div class="ayuda">Escribe el número de venta (está en el ticket). Puedes reembolsar el dinero o cambiar por otro producto.</div>
    </div>

    <div class="tarjeta">
      <div class="lista-cab"><h2>Historial</h2>
        <div class="segmentado" style="margin:0;">
          <button id="dv-seg-pendientes" class="activo">Pendientes</button>
          <button id="dv-seg-todas">Todas</button>
        </div>
      </div>
      <div id="dv-lista"><div class="vacio">Cargando...</div></div>
    </div>`;

  document.getElementById('dv-consultar').onclick = () => consultarVentaDevolucion();
  document.getElementById('dv-idventa').addEventListener('keydown', e => { if (e.key === 'Enter') consultarVentaDevolucion(); });

  async function consultarVentaDevolucion() {
    const idventa = Number(document.getElementById('dv-idventa').value);
    const cont = document.getElementById('dv-consulta-resultado');
    if (!idventa) return;
    cont.innerHTML = '<div class="vacio">Consultando...</div>';
    try {
      const venta = await api('GET', `/api/devoluciones/venta/${idventa}`);
      dibujarConsultaVenta(cont, venta);
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }

  function dibujarConsultaVenta(cont, venta) {
    if (!venta.elegible) {
      cont.innerHTML = `<div class="mensaje error">${escapar(venta.motivo || 'Esta venta no admite devoluciones.')}</div>`;
      return;
    }
    const devolvibles = (venta.lineas || []).filter(l => l.disponible > 0);
    if (devolvibles.length === 0) {
      cont.innerHTML = `<div class="mensaje info">Ya se devolvió todo lo de esta venta.</div>`;
      return;
    }
    cont.innerHTML = `
      <div class="ayuda">Venta #${venta.idventa} · ${escapar(venta.nombreCliente || 'Público general')} · ${formatoDinero(venta.total)}
        ${venta.devolucionHasta ? ' · Plazo hasta ' + escapar(venta.devolucionHasta) : ''}</div>
      ${devolvibles.map(l => `
        <div style="border-top:1px solid var(--gris-claro); padding:10px 0;">
          <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
            <input type="checkbox" class="dv-linea-chk" data-idx="${l.iddetalleVenta}" style="width:auto;">
            ${escapar(l.nombreProducto)}${l.imei ? ' · IMEI ' + escapar(l.imei) : ''} — ${formatoDinero(l.precioUnitario)} c/u (disponible: ${l.disponible})
          </label>
          ${!l.imei && l.disponible > 1 ? `<div style="margin-left:26px; margin-top:4px;"><label>Cantidad a devolver</label>
            <input type="number" class="dv-linea-cant" data-idx="${l.iddetalleVenta}" min="1" max="${l.disponible}" value="${l.disponible}" style="width:80px;" disabled></div>` : ''}
          <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none; margin-left:26px; margin-top:4px;">
            <input type="checkbox" class="dv-linea-danado" data-idx="${l.iddetalleVenta}" style="width:auto;"> Dañado (no regresa a inventario)
          </label>
        </div>`).join('')}
      <label class="obligatorio" style="margin-top:10px;">Motivo</label>
      <textarea id="dv-motivo" placeholder="Por qué se devuelve"></textarea>
      <label class="obligatorio">¿Qué se hace?</label>
      <div class="segmentado" style="margin:0 0 8px 0;">
        <button type="button" id="dv-tipo-reembolso" class="activo">Reembolso</button>
        <button type="button" id="dv-tipo-cambio">Cambio por otro producto</button>
      </div>
      <div id="dv-bloque-reembolso">
        <label class="obligatorio">Cómo se reembolsa</label>
        <select id="dv-metodo-reembolso">
          <option value="1">Efectivo</option>
          <option value="2">Tarjeta</option>
          <option value="3">Transferencia</option>
        </select>
      </div>
      <div id="dv-bloque-cambio" class="oculto">
        <label class="obligatorio">Lo que se lleva el cliente</label>
        <div class="buscador buscar-ic">${ic('search')}<input id="dv-cambio-buscar" placeholder="Buscar producto por nombre, código, modelo o IMEI..." autocomplete="off"></div>
        <div id="dv-cambio-resultados"></div>
        <div id="dv-cambio-lista"></div>
        <div id="dv-cambio-resumen" class="mixto-estado"></div>
        <div id="dv-cambio-dif" class="oculto">
          <label class="obligatorio">Cómo paga la diferencia</label>
          <select id="dv-metodo-diferencia"><option value="1">Efectivo</option><option value="2">Tarjeta</option><option value="3">Transferencia</option></select>
        </div>
      </div>
      <button id="dv-solicitar" class="btn btn-verde" style="margin-top:10px;">Solicitar devolución</button>`;

    // ── Cambio: el producto nuevo se elige del catálogo de la tienda de la venta ──
    let esCambio = false;
    let catalogo = null;                // se pide la primera vez que se elige «Cambio»
    const nuevos = [];                  // { idprodmaster, codpro, nombre, cantidad, precio (al que se entrega), lista (lo que cuesta hoy), imei, stock }
    const contBuscar = document.getElementById('dv-cambio-buscar');
    const contRes = document.getElementById('dv-cambio-resultados');
    const contLista = document.getElementById('dv-cambio-lista');

    /** Lo que vale lo que se devuelve, según lo marcado. */
    const totalDevuelto = () => {
      let t = 0;
      cont.querySelectorAll('.dv-linea-chk:checked').forEach(chk => {
        const l = devolvibles.find(x => String(x.iddetalleVenta) === chk.dataset.idx);
        const ci = cont.querySelector(`.dv-linea-cant[data-idx="${chk.dataset.idx}"]`);
        t += Number(l.precioUnitario) * (ci ? Number(ci.value) || 0 : 1);
      });
      return Math.round(t * 100) / 100;
    };
    const totalNuevo = () => Math.round(nuevos.reduce((s, n) => s + n.cantidad * n.precio, 0) * 100) / 100;

    const dibujarNuevos = () => {
      contLista.innerHTML = nuevos.length === 0 ? '' : nuevos.map((n, k) => `
        <div class="dv-nuevo" style="border-top:1px solid var(--gris-claro); padding:10px 0;">
          <div>${escapar(n.nombre)}${n.imei ? ' · IMEI ' + escapar(n.imei) : ''}</div>
          <div style="display:flex; align-items:center; gap:8px; margin-top:6px;">
            ${n.imei ? '1 pieza' : `<input type="number" class="dv-nuevo-cant" data-k="${k}" min="1" max="${n.stock}" value="${n.cantidad}" style="width:72px;">`}
            <span class="ayuda" style="margin:0;">× $</span>
            <input type="number" class="dv-nuevo-precio" data-k="${k}" min="0.01" step="0.01" inputmode="decimal" value="${n.precio}" style="width:96px;" title="Precio al que se entrega">
            <b class="dv-nuevo-sub" style="margin-left:auto;">${formatoDinero(n.cantidad * n.precio)}</b>
            <button type="button" class="btn btn-gris btn-chico dv-nuevo-quitar" data-k="${k}" title="Quitar" style="flex:0 0 auto;">${ic('x')}</button>
          </div>
          <div class="dv-nuevo-aviso ayuda" data-k="${k}" style="margin:4px 0 0;"></div>
        </div>`).join('');
      contLista.querySelectorAll('.dv-nuevo-precio').forEach(inp => inp.addEventListener('input', () => {
        const n = nuevos[Number(inp.dataset.k)];
        n.precio = Math.max(0, Math.round(Number(inp.value) * 100) / 100) || 0;
        inp.closest('.dv-nuevo').querySelector('.dv-nuevo-sub').textContent = formatoDinero(n.cantidad * n.precio);
        avisoPrecio(Number(inp.dataset.k));
        resumenCambio();
      }));
      nuevos.forEach((n, k) => avisoPrecio(k));
      contLista.querySelectorAll('.dv-nuevo-quitar').forEach(b => b.onclick = () => { nuevos.splice(Number(b.dataset.k), 1); dibujarNuevos(); });
      contLista.querySelectorAll('.dv-nuevo-cant').forEach(inp => inp.addEventListener('input', () => {
        const n = nuevos[Number(inp.dataset.k)];
        n.cantidad = Math.max(1, Math.min(n.stock, Math.floor(Number(inp.value)) || 1));
        resumenCambio();
        inp.closest('.dv-nuevo').querySelector('.dv-nuevo-sub').textContent = formatoDinero(n.cantidad * n.precio);
      }));
      resumenCambio();
    };
    /** Entregarlo por menos de lo que cuesta es un precio especial: se avisa aquí y solo un administrador lo aprueba. */
    const avisoPrecio = (k) => {
      const n = nuevos[k];
      const el = contLista.querySelector(`.dv-nuevo-aviso[data-k="${k}"]`);
      if (!n || !el) return;
      const especial = n.lista > 0 && n.precio + 0.004 < n.lista;
      el.className = 'dv-nuevo-aviso ayuda' + (especial ? ' mensaje info' : '');
      el.innerHTML = especial
        ? `Precio especial: en el sistema cuesta ${formatoDinero(n.lista)} y se entrega en ${formatoDinero(n.precio)}. Un administrador debe aprobar este cambio.`
        : (n.lista > 0 ? `Precio en el sistema: ${formatoDinero(n.lista)}` : '');
      if (esCambio) el.insertAdjacentHTML('beforeend', ` <button type="button" class="btn btn-gris btn-chico dv-igualar" data-k="${k}">Dejarlo al precio de lo devuelto</button>`);
      el.querySelectorAll('.dv-igualar').forEach(b => b.onclick = () => {
        const dev = totalDevuelto();
        if (!(dev > 0)) { mostrarMensaje(root, 'Marca arriba lo que se devuelve para igualar su precio.', 'info'); return; }
        n.precio = Math.round(dev / n.cantidad * 100) / 100;
        dibujarNuevos();
      });
    };
    const resumenCambio = () => {
      const resumen = document.getElementById('dv-cambio-resumen');
      const dev = totalDevuelto(), nuevo = totalNuevo();
      document.getElementById('dv-cambio-dif').classList.toggle('oculto', !(nuevo > dev + 0.004));
      if (!esCambio) return;
      if (nuevos.length === 0) { resumen.textContent = dev > 0 ? `Devuelve ${formatoDinero(dev)}: elige lo que se lleva.` : ''; resumen.className = 'mixto-estado'; return; }
      if (nuevo + 0.004 < dev) { resumen.textContent = `Devuelve ${formatoDinero(dev)} → se lleva ${formatoDinero(nuevo)}: debe valer igual o más que lo devuelto.`; resumen.className = 'mixto-estado falta'; return; }
      resumen.textContent = `Devuelve ${formatoDinero(dev)} → se lleva ${formatoDinero(nuevo)}` + (nuevo > dev + 0.004 ? ` · diferencia a cobrar ${formatoDinero(nuevo - dev)}` : ' · sin diferencia')
        + (nuevos.some(n => n.lista > 0 && n.precio + 0.004 < n.lista) ? ' · lleva precio especial: lo aprueba un administrador' : '');
      resumen.className = 'mixto-estado ok';
    };
    cont.querySelectorAll('.dv-linea-chk, .dv-linea-cant').forEach(el => el.addEventListener('input', resumenCambio));
    cont.querySelectorAll('.dv-linea-chk').forEach(el => el.addEventListener('change', resumenCambio));

    const agregarNuevo = (p, imei, precio) => {
      if (imei && nuevos.some(n => n.imei === imei)) { mostrarMensaje(root, 'Esa unidad ya está en la lista.', 'info'); return; }
      const ya = !imei ? nuevos.find(n => n.codpro === p.codpro) : null;
      if (ya) { if (ya.cantidad < ya.stock) ya.cantidad++; }
      else nuevos.push({ idprodmaster: p.idProductoMaster, codpro: p.esEquipo ? null : p.codpro, nombre: p.nombreProductoMaster, cantidad: 1, precio: Number(precio), lista: Number(precio), imei: imei || null, stock: p.esEquipo ? 1 : Number(p.stock) });
      contBuscar.value = ''; contRes.innerHTML = '';
      dibujarNuevos();
    };
    const buscarNuevos = () => {
      const q = contBuscar.value.trim();
      if (q.length < 2 || !catalogo) { contRes.innerHTML = ''; return; }
      const lista = filtrarProductos(catalogo, q).slice(0, 8);
      contRes.innerHTML = lista.length === 0 ? '<div class="vacio">Sin resultados.</div>' : lista.map(p => `
        <div class="orden-item pos-fila" data-codpro="${escapar(p.codpro)}">
          <div class="pos-fila-cuerpo">
            <div class="orden-folio">${escapar(p.nombreProductoMaster)}</div>
            <div class="orden-cliente">${p.esEquipo ? Number(p.stock) + ' disponible' + (Number(p.stock) === 1 ? '' : 's') : escapar(p.codpro) + ' · Stock: ' + (p.tipo === 'SERVICIO' ? '∞' : Number(p.stock))}</div>
          </div>
          ${p.esEquipo ? `<div class="grupo-botones pos-imeis">${p.imeisDisponibles.map(u => `<button type="button" class="btn btn-azul btn-chico dv-agregar-imei" data-imei="${escapar(u.imei)}">${escapar(u.imei)} · ${formatoDinero(u.precioVenta)}</button>`).join('')}</div>`
            : `<span class="pos-precio">${formatoDinero(p.precioFinal ?? p.preciopub)} <span class="pv-mas">${ic('plus')}</span></span>`}
        </div>`).join('');
      contRes.querySelectorAll('.orden-item').forEach(el => {
        const p = lista.find(x => x.codpro === el.dataset.codpro);
        if (p.esEquipo) el.querySelectorAll('.dv-agregar-imei').forEach(b => b.onclick = (ev) => {
          ev.stopPropagation();
          const u = p.imeisDisponibles.find(x => x.imei === b.dataset.imei);
          agregarNuevo(p, u.imei, u.precioVenta);
        });
        else el.onclick = () => agregarNuevo(p, null, p.precioFinal ?? p.preciopub);
      });
    };
    contBuscar.addEventListener('input', buscarNuevos);

    const elegirTipo = async (cambio) => {
      esCambio = cambio;
      document.getElementById('dv-tipo-reembolso').classList.toggle('activo', !cambio);
      document.getElementById('dv-tipo-cambio').classList.toggle('activo', cambio);
      document.getElementById('dv-bloque-reembolso').classList.toggle('oculto', cambio);
      document.getElementById('dv-bloque-cambio').classList.toggle('oculto', !cambio);
      if (cambio && !catalogo) {
        contRes.innerHTML = '<div class="vacio">Cargando catálogo...</div>';
        try {
          catalogo = (await catalogoConEquipos(venta.codti)).filter(p => p.tipo !== 'SERVICIO' && Number(p.stock) > 0);
          contRes.innerHTML = '';
          buscarNuevos();
        } catch (err) {
          contRes.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
        }
      }
      resumenCambio();
    };
    document.getElementById('dv-tipo-reembolso').onclick = () => elegirTipo(false);
    document.getElementById('dv-tipo-cambio').onclick = () => elegirTipo(true);

    cont.querySelectorAll('.dv-linea-chk').forEach(chk => {
      chk.addEventListener('change', () => {
        const cantInput = cont.querySelector(`.dv-linea-cant[data-idx="${chk.dataset.idx}"]`);
        if (cantInput) cantInput.disabled = !chk.checked;
      });
    });

    document.getElementById('dv-solicitar').onclick = async (e) => {
      const lineas = [];
      cont.querySelectorAll('.dv-linea-chk:checked').forEach(chk => {
        const idx = chk.dataset.idx;
        const linea = devolvibles.find(l => String(l.iddetalleVenta) === idx);
        const cantInput = cont.querySelector(`.dv-linea-cant[data-idx="${idx}"]`);
        const cantidad = cantInput ? Number(cantInput.value) : 1;
        const danado = cont.querySelector(`.dv-linea-danado[data-idx="${idx}"]`)?.checked;
        lineas.push({ iddetalleVenta: linea.iddetalleVenta, cantidad, reingresa: !danado });
      });
      const motivo = document.getElementById('dv-motivo').value.trim();
      if (lineas.length === 0) { mostrarMensaje(root, 'Selecciona al menos un producto.', 'error'); return; }
      if (!motivo) { mostrarMensaje(root, 'Escribe el motivo de la devolución.', 'error'); return; }

      const payload = { idventa: venta.idventa, tipo: esCambio ? 2 : 1, motivo, lineas };
      if (esCambio) {
        if (nuevos.length === 0) { mostrarMensaje(root, 'Elige el producto que se lleva el cliente.', 'error'); return; }
        if (nuevos.some(n => !(n.precio > 0))) { mostrarMensaje(root, 'Escribe el precio al que se entrega cada producto.', 'error'); return; }
        const dev = totalDevuelto(), nuevo = totalNuevo();
        if (nuevo + 0.004 < dev) { mostrarMensaje(root, `Lo que se lleva (${formatoDinero(nuevo)}) debe valer igual o más que lo devuelto (${formatoDinero(dev)}).`, 'error'); return; }
        payload.cambio = {
          lineas: nuevos.map(n => ({ idprodmaster: n.idprodmaster, codpro: n.codpro, cantidad: n.cantidad, precioUnitarioFinal: n.precio, imei: n.imei })),
          metodoPago: nuevo > dev + 0.004 ? Number(document.getElementById('dv-metodo-diferencia').value) : null,
        };
      } else {
        payload.metodoReembolso = Number(document.getElementById('dv-metodo-reembolso').value);
      }
      e.target.disabled = true;
      e.target.innerHTML = '<span class="spinner"></span> Enviando...';
      try {
        const dev = await api('POST', '/api/devoluciones', payload);
        mostrarMensaje(root, `Devolución ${dev.folio} solicitada. Queda pendiente de aprobación${dev.requiereAdministrador ? ' de un administrador (entrega un producto a menos de su precio)' : ''}.`, 'ok');
        setTimeout(() => pantallaDevoluciones(), 1200);
      } catch (err) {
        mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
        e.target.disabled = false;
        e.target.textContent = 'Solicitar devolución';
      }
    };
  }

  let soloPendientes = true;
  const segPend = document.getElementById('dv-seg-pendientes');
  const segTodas = document.getElementById('dv-seg-todas');
  segPend.onclick = () => { soloPendientes = true; segPend.classList.add('activo'); segTodas.classList.remove('activo'); cargarLista(); };
  segTodas.onclick = () => { soloPendientes = false; segTodas.classList.add('activo'); segPend.classList.remove('activo'); cargarLista(); };

  async function cargarLista() {
    const cont = document.getElementById('dv-lista');
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      const todas = await api('GET', '/api/devoluciones');
      const cuenta = (e) => todas.filter(d => d.estadoDisplay === e);
      const poner = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = v; };
      poner('dv-k-pend', String(cuenta('Pendiente').length));
      poner('dv-k-proc', String(cuenta('Procesada').length));
      poner('dv-k-rech', String(cuenta('Rechazada').length));
      poner('dv-k-monto', formatoDinero(cuenta('Procesada').reduce((sum, d) => sum + Number(d.totalDevuelto || 0), 0)));
      const lista = soloPendientes ? cuenta('Pendiente') : todas;
      if (lista.length === 0) { cont.innerHTML = '<div class="vacio">Sin devoluciones.</div>'; return; }
      cont.innerHTML = lista.map(d => `
        <div class="orden-item" data-id="${d.iddevolucion}">
          <div class="orden-cab">
            <span class="orden-folio">${escapar(d.folio)}</span>
            ${pastillaDevolucion(d.estadoDisplay)}
          </div>
          <div class="orden-equipo">${escapar(d.nombreCliente || 'Público general')} · Venta #${d.idventa} · ${escapar(d.tipoDisplay)}</div>
          <div class="orden-meta">
            <span class="orden-fecha">${formatoFecha(d.fechaSolicitud)}</span>
            <span style="font-weight:700;">${formatoDinero(d.totalDevuelto)}</span>
          </div>
        </div>`).join('');
      cont.querySelectorAll('.orden-item').forEach(el => el.onclick = () => navegar('#/devolucion/' + el.dataset.id));
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }
  cargarLista();
}

async function pantallaDevolucionDetalle(id) {
  const s = Sesion.obtener();
  if (!Sesion.tiene('DEVOLUCION_SOLICITAR')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver devoluciones.</div>'; return; }
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let d;
  try {
    d = await api('GET', '/api/devoluciones/' + id);
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/devoluciones')">Volver</button></div>`;
    return;
  }

  // un cambio con un producto a menos de su precio solo lo aprueba un administrador
  const soloAdmin = d.requiereAdministrador && !['ROOT', 'ADMIN'].includes(s && s.rol);
  root.innerHTML = `
    ${cabeceraPantalla(ic('undo-2') + ' ' + escapar(d.folio), 'Detalle de la devolución')}
    <div class="tarjeta">
      <div class="orden-cab">
        ${pastillaDevolucion(d.estadoDisplay)}
        <span class="ayuda">${escapar(d.tipoDisplay)}</span>
      </div>
      <div class="ayuda" style="margin-top:6px;">${escapar(d.nombreTienda)} · Venta #${d.idventa}${d.nombreCliente ? ' · ' + escapar(d.nombreCliente) : ''}</div>
      <h2>Motivo</h2>
      <div>${escapar(d.motivo)}</div>
      <h2>Productos</h2>
      ${(d.lineas || []).map(l => `
        <div class="detalle-fila">
          <span class="k">${escapar(l.nombreProducto)}${l.imei ? ' · IMEI ' + escapar(l.imei) : ''} × ${l.cantidad}${l.reingresa === false ? ' (dañado, no regresó)' : ''}</span>
          <span class="v">${formatoDinero(l.subtotal)}</span>
        </div>`).join('')}
      <div class="detalle-fila" style="font-weight:800;">
        <span class="k">Total devuelto</span>
        <span class="v">${formatoDinero(d.totalDevuelto)}</span>
      </div>
      ${d.descripcionMetodoReembolso ? `<div class="ayuda">Reembolso: ${escapar(d.descripcionMetodoReembolso)}</div>` : ''}
      ${(d.cambio || []).length > 0 ? `
        <h2>Lo que se lleva el cliente</h2>
        ${d.cambio.map(l => `
          <div class="detalle-fila">
            <span class="k">${escapar(l.nombreProducto)}${l.imei ? ' · IMEI ' + escapar(l.imei) : ''} × ${l.cantidad}${l.precioEspecial ? ` · <b>precio especial</b> (lista ${formatoDinero(l.precioLista)}, se entrega en ${formatoDinero(l.precioUnitario)})` : ''}</span>
            <span class="v">${formatoDinero(l.subtotal)}</span>
          </div>`).join('')}
        <div class="detalle-fila" style="font-weight:800;">
          <span class="k">Total del cambio</span>
          <span class="v">${formatoDinero(d.totalCambio)}</span>
        </div>
        <div class="ayuda">${Number(d.diferencia) > 0.004 ? `Diferencia a cobrar: ${formatoDinero(d.diferencia)}` : 'Sin diferencia'}${d.idventaCambio ? ` · Venta del cambio #${d.idventaCambio}` : ''}</div>` : ''}
      <div class="ayuda" style="margin-top:10px;">Solicitó ${escapar(d.nombreSolicita)} · ${formatoFecha(d.fechaSolicitud)}</div>
      ${d.nombreResuelve ? `<div class="ayuda">Resolvió ${escapar(d.nombreResuelve)} · ${formatoFecha(d.fechaResolucion)}${d.comentarioResolucion ? ': ' + escapar(d.comentarioResolucion) : ''}</div>` : ''}
    </div>
    ${d.estado === 1 && Sesion.tiene('DEVOLUCION_APROBAR') ? `
      <div class="tarjeta">
        <h2 style="margin-top:0;">Resolver</h2>
        ${soloAdmin ? '<div class="mensaje info">Este cambio entrega un producto a menos de su precio: solo un administrador lo aprueba. Tú puedes rechazarlo.</div>' : ''}
        <label>Comentario</label>
        <textarea id="dv-comentario" placeholder="${soloAdmin ? 'Obligatorio para rechazar' : 'Opcional para aprobar; obligatorio para rechazar'}"></textarea>
        <div class="fila">
          ${soloAdmin ? '' : `<button id="dv-aprobar" class="btn btn-verde">${ic('check')} Aprobar</button>`}
          <button id="dv-rechazar" class="btn btn-rojo">${ic('x')} Rechazar</button>
        </div>
      </div>` : ''}
    <button class="btn btn-gris" onclick="navegar('#/devoluciones')" style="margin-top:10px;">Volver</button>`;

  if (d.estado === 1 && Sesion.tiene('DEVOLUCION_APROBAR')) {
    if (document.getElementById('dv-aprobar')) document.getElementById('dv-aprobar').onclick = async (e) => {
      e.target.disabled = true;
      try {
        await api('POST', `/api/devoluciones/${id}/aprobar`, { comentario: document.getElementById('dv-comentario').value.trim() || null });
        mostrarMensaje(root, 'Devolución aprobada.', 'ok');
        pantallaDevolucionDetalle(id);
      } catch (err) {
        mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
        e.target.disabled = false;
      }
    };
    document.getElementById('dv-rechazar').onclick = async (e) => {
      const comentario = document.getElementById('dv-comentario').value.trim();
      if (!comentario) { mostrarMensaje(root, 'Escribe el motivo del rechazo.', 'error'); return; }
      e.target.disabled = true;
      try {
        await api('POST', `/api/devoluciones/${id}/rechazar`, { comentario });
        mostrarMensaje(root, 'Devolución rechazada.', 'ok');
        pantallaDevolucionDetalle(id);
      } catch (err) {
        mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
        e.target.disabled = false;
      }
    };
  }
}

// ── Traspasos ────────────────────────────────────────────────────────────
//
// Envíos (una tienda manda mercancía y la otra confirma al recibirla) y solicitudes (una tienda le pide mercancía a
// otra, que la acepta —eligiendo los IMEI de los equipos— o la rechaza). Solo encargados y administradores
// (los mismos roles que permite la API). Un encargado opera con su tienda; un administrador elige la sucursal.

const esEquipoTipo = tipo => tipo === 'CELULAR' || tipo === 'TABLET';

function pastillaTraspaso(t) {
  const clase = !t.activo ? 'cancelada' : ({ 1: 'recibida', 2: 'lista', 3: 'reparacion', 4: 'lista', 5: 'cancelada' })[t.estado] || 'pendiente';
  return `<span class="pastilla ${clase}">${escapar(t.estadoDisplay)}</span>`;
}

/** Sucursal con la que se opera: el encargado, la suya; un administrador la elige. Devuelve el codti inicial. */
async function dibujarSelectorSucursal(cont, s, alCambiar) {
  if (!SUPERIOR.includes(s.rol)) {
    cont.innerHTML = '<div class="ayuda">Sucursal: <strong>tu tienda</strong></div>';
    return s.codti;
  }
  cont.innerHTML = '<label class="obligatorio">Sucursal</label><select><option>Cargando...</option></select>';
  try {
    const tiendas = await api('GET', '/api/tiendas');
    const sel = cont.querySelector('select');
    sel.innerHTML = tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('');
    const inicial = tiendas.find(t => t.codti === s.codti)?.codti ?? tiendas[0]?.codti;
    if (inicial != null) sel.value = inicial;
    sel.onchange = () => alCambiar(Number(sel.value));
    return inicial;
  } catch {
    cont.innerHTML = '<div class="mensaje info">No se pudo cargar la lista de sucursales (sin conexión).</div>';
    return null;
  }
}

async function pantallaTraspasos() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('TRASPASOS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar traspasos.</div>'; return; }

  root.innerHTML = `
    ${cabeceraPantalla(ic('truck') + ' Traspasos', 'Mercancía que se envía y se pide entre sucursales', `
      <button id="tr-faltantes" class="btn btn-gris">${ic('triangle-alert')} Faltantes por resolver <span id="tr-falt-n"></span></button>
      <button id="tr-nueva-solicitud" class="btn btn-gris">${ic('inbox')} Pedir mercancía</button>
      <button id="tr-nuevo-envio" class="btn btn-azul">${ic('cloud-upload')} Enviar mercancía</button>`)}
    <div class="kp-h">
      ${kpiH('c4', 'clock', '…', 'Por atender', 'tr-k-pend')}
      ${kpiH('c6', 'triangle-alert', '…', 'Faltantes por resolver', 'tr-k-falt')}
      ${kpiH('c1', 'truck', '…', 'Traspasos de la sucursal', 'tr-k-total')}
    </div>
    <div class="tarjeta iv-filtros">
      <div class="iv-filtros-fila fila-2">
        <div id="tr-tienda"></div>
        <div class="segmentado" style="margin:0;">
          <button id="tr-seg-pend" class="activo">Por atender</button>
          <button id="tr-seg-todos">Todos</button>
        </div>
      </div>
      <div id="tr-lista" style="margin-top:14px;"><div class="vacio">Cargando...</div></div>
    </div>`;

  let codti = await dibujarSelectorSucursal(document.getElementById('tr-tienda'), s, (c) => { codti = c; cargar(); });
  let soloPendientes = true;
  const segPend = document.getElementById('tr-seg-pend');
  const segTodos = document.getElementById('tr-seg-todos');
  segPend.onclick = () => { soloPendientes = true; segPend.classList.add('activo'); segTodos.classList.remove('activo'); cargar(); };
  segTodos.onclick = () => { soloPendientes = false; segTodos.classList.add('activo'); segPend.classList.remove('activo'); cargar(); };
  document.getElementById('tr-nuevo-envio').onclick = () => navegar('#/traspaso-nuevo/envio');
  document.getElementById('tr-nueva-solicitud').onclick = () => navegar('#/traspaso-nuevo/solicitud');
  document.getElementById('tr-faltantes').onclick = () => navegar('#/faltantes');

  async function cargar() {
    if (codti == null) return;
    const cont = document.getElementById('tr-lista');
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      const [pendientes, todos] = await Promise.all([
        api('GET', `/api/traspasos/tienda/${codti}/pendientes`),
        api('GET', `/api/traspasos/tienda/${codti}`),
      ]);
      // Una solicitud aceptada y el envío que generó son un solo traspaso (mismo folio): se ve el envío
      const conEnvio = new Set((todos || []).filter(x => x.idtraspasoRef != null).map(x => x.idtraspasoRef));
      const lista = (soloPendientes ? pendientes : todos).filter(x => !(x.tipo === 2 && x.estado === 4 && conEnvio.has(x.idtraspaso)));
      const ponerK = (id, v) => { const el = document.getElementById(id); if (el) el.textContent = String(v); };
      ponerK('tr-k-pend', pendientes.length);
      if (todos) ponerK('tr-k-total', todos.length);
      if (lista.length === 0) {
        cont.innerHTML = `<div class="vacio">${soloPendientes ? 'No tienes traspasos por atender.' : 'Sin traspasos.'}</div>`;
      } else {
        const porMiDe = (t) => t.activo && t.codtiDestino === codti
          ? (t.tipo === 1 && t.estado === 1 ? ic('package') + ' Por recibir' : (t.tipo === 2 && (t.estado === 1 || t.estado === 3) ? ic('clipboard-pen') + ' Por resolver' : ''))
          : '';
        cont.innerHTML = `
          <div class="tabla-cont"><table class="tabla">
            <thead><tr><th>Traspaso</th><th>Fecha</th><th>Origen</th><th>Destino</th><th>Productos</th><th>Pendiente</th><th>Estado</th></tr></thead>
            <tbody>${lista.map(t => `
              <tr data-id="${t.idtraspaso}">
                <td>#${t.folio || t.idtraspaso} · ${escapar(t.tipoDisplay)}</td><td>${formatoFecha(t.fechaCreacion)}</td>
                <td>${escapar(t.nombreTiendaOrigen)}</td><td>${escapar(t.nombreTiendaDestino)}</td>
                <td>${(t.lineas || []).length}</td><td><strong>${porMiDe(t)}</strong></td><td>${pastillaTraspaso(t)}</td>
              </tr>`).join('')}</tbody>
          </table></div>
          <div class="inv-tarjetas">${lista.map(t => {
            const porMi = porMiDe(t);
            return `
            <div class="orden-item" data-id="${t.idtraspaso}">
              <div class="orden-cab">
                <span class="orden-folio">#${t.folio || t.idtraspaso} · ${escapar(t.tipoDisplay)}</span>
                ${pastillaTraspaso(t)}
              </div>
              <div class="orden-equipo">${escapar(t.nombreTiendaOrigen)} → ${escapar(t.nombreTiendaDestino)}</div>
              <div class="orden-meta">
                <span class="orden-fecha">${formatoFecha(t.fechaCreacion)}</span>
                <span>${(t.lineas || []).length} producto(s)${porMi ? ' · <strong>' + porMi + '</strong>' : ''}</span>
              </div>
            </div>`; }).join('')}</div>`;
        cont.querySelectorAll('[data-id]').forEach(el => el.onclick = () => navegar('#/traspaso/' + el.dataset.id));
      }
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
    api('GET', `/api/traspasos/faltantes?codti=${codti}`).then(f => {
      const n = document.getElementById('tr-falt-n');
      if (n) n.textContent = f.length > 0 ? `(${f.length})` : '';
      const k = document.getElementById('tr-k-falt');
      if (k) k.textContent = String(f.length);
    }).catch(() => {});
  }
  cargar();
}

async function pantallaTraspasoDetalle(id) {
  const s = Sesion.obtener();
  if (!Sesion.tiene('TRASPASOS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar traspasos.</div>'; return; }
  root.innerHTML = '<div class="vacio">Cargando...</div>';
  let t;
  try {
    t = await api('GET', '/api/traspasos/' + id);
  } catch (err) {
    root.innerHTML = `<div class="tarjeta"><div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>
      <button class="btn btn-gris" onclick="navegar('#/traspasos')">Volver</button></div>`;
    return;
  }

  const superior = SUPERIOR.includes(s.rol);
  const soyOrigen = superior || s.codti === t.codtiOrigen;
  const soyDestino = superior || s.codti === t.codtiDestino;
  const esEnvio = t.tipo === 1;
  // Una solicitud nueva se marca como leída en cuanto la tienda que surte la abre
  if (!esEnvio && t.activo && t.estado === 1 && soyDestino) {
    try { t = await api('POST', `/api/traspasos/${id}/leer`); } catch { /* no es grave: se puede atender igual */ }
  }
  const abierto = t.activo && (esEnvio ? t.estado === 1 : (t.estado === 1 || t.estado === 3));
  const lineas = t.lineas || [];

  root.innerHTML = `
    ${cabeceraPantalla(ic('truck') + ' Traspaso #' + (t.folio || t.idtraspaso), 'Mercancía que se mueve entre sucursales')}
    <div class="tarjeta">
      <div class="orden-cab">${pastillaTraspaso(t)}<span class="ayuda">${escapar(t.tipoDisplay)}</span></div>
      <div class="ayuda" style="margin-top:6px;">${escapar(t.nombreTiendaOrigen)} → ${escapar(t.nombreTiendaDestino)}</div>
      <h2>Productos</h2>
      ${lineas.map(l => `
        <div class="detalle-fila">
          <span class="k">${escapar(l.nombreProducto)}<br><span class="ayuda">${[l.codpro ? escapar(l.codpro) : '', ...(l.imeis || []).map(escapar)].filter(Boolean).join(' · ')}</span></span>
          <span class="v" style="white-space:nowrap; margin-left:12px;">× ${Number(l.cantidad)}${esEnvio && t.estado === 2 && l.cantidadRecibida != null ? ' (llegó ' + Number(l.cantidadRecibida) + ')' : ''}</span>
        </div>
        ${Number(l.faltantePendiente) > 0 ? `<div class="ayuda" style="color:#b91c1c;">${ic('triangle-alert')} Faltan por resolver: ${Number(l.faltantePendiente)}</div>` : ''}`).join('')}
      <div class="ayuda" style="margin-top:10px;">Lo creó ${escapar(t.nombreCrea || '')} · ${formatoFecha(t.fechaCreacion)}</div>
      ${t.nombreValida ? `<div class="ayuda">Lo resolvió ${escapar(t.nombreValida)} · ${formatoFecha(t.fechaActualizacion)}</div>` : ''}
      ${t.motivoRechazo ? `<div class="mensaje error" style="margin-top:8px;">Motivo del rechazo: ${escapar(t.motivoRechazo)}</div>` : ''}
      ${t.comentarioRecepcion ? `<div class="ayuda">Comentario de la recepción: ${escapar(t.comentarioRecepcion)}</div>` : ''}
      ${t.idtraspasoRef ? `<div class="ayuda">Viene de la solicitud <span class="enlace" onclick="navegar('#/traspaso/${t.idtraspasoRef}')">#${t.idtraspasoRef}</span> (mismo folio)</div>` : ''}
      ${esEnvio && t.conFaltantes ? `<button class="btn btn-ambar btn-chico" onclick="navegar('#/faltantes')" style="margin-top:8px;">${ic('triangle-alert')} Ver faltantes</button>` : ''}
    </div>
    <div id="tr-acciones"></div>
    <button class="btn btn-gris" onclick="navegar('#/traspasos')" style="margin-top:10px;">Volver</button>`;

  const acciones = document.getElementById('tr-acciones');
  const fallo = (err, boton, texto) => {
    mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
    if (boton) { boton.disabled = false; if (texto) boton.textContent = texto; }
  };
  const refrescar = (mensaje) => { mostrarMensaje(root, mensaje, 'ok'); setTimeout(() => pantallaTraspasoDetalle(id), 900); };

  // ── Recibir un envío ──
  if (esEnvio && abierto && soyDestino) {
    acciones.insertAdjacentHTML('beforeend', `
      <div class="tarjeta">
        <h2 style="margin-top:0;">Recibir mercancía</h2>
        <div class="ayuda">Confirma que llegó todo. Si algo no llegó, márcalo: queda como faltante por resolver.</div>
        ${lineas.map((l, i) => `
          <div style="border-top:1px solid var(--gris-claro); padding:10px 0;">
            <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
              <input type="checkbox" class="tr-falta-chk" data-i="${i}" style="width:auto;"> No llegó completo: ${escapar(l.nombreProducto)}
            </label>
            <div class="tr-falta-det oculto" data-i="${i}" style="margin-left:26px;">
              ${esEquipoTipo(l.tipoProducto)
                ? (l.imeis || []).map(im => `<label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
                    <input type="checkbox" class="tr-falta-imei" data-i="${i}" value="${escapar(im)}" style="width:auto;"> ${escapar(im)} no llegó</label>`).join('')
                : `<label>Cantidad que NO llegó (de ${Number(l.cantidad)})</label>
                   <input type="number" class="tr-falta-cant" data-i="${i}" min="1" max="${Number(l.cantidad)}" value="1" style="width:100px;">`}
            </div>
          </div>`).join('')}
        <label>Comentario</label>
        <textarea id="tr-comentario" placeholder="Obligatorio si algo no llegó: qué pasó"></textarea>
        <button id="tr-recibir" class="btn btn-verde">${ic('check')} Confirmar recepción</button>
      </div>`);
    acciones.querySelectorAll('.tr-falta-chk').forEach(chk => chk.onchange = () =>
      acciones.querySelector(`.tr-falta-det[data-i="${chk.dataset.i}"]`).classList.toggle('oculto', !chk.checked));
    document.getElementById('tr-recibir').onclick = async (e) => {
      const faltantes = [];
      for (const chk of acciones.querySelectorAll('.tr-falta-chk:checked')) {
        const l = lineas[Number(chk.dataset.i)];
        if (esEquipoTipo(l.tipoProducto)) {
          const imeis = [...acciones.querySelectorAll(`.tr-falta-imei[data-i="${chk.dataset.i}"]:checked`)].map(x => x.value);
          if (imeis.length === 0) { mostrarMensaje(root, `Marca cuál IMEI no llegó de ${l.nombreProducto}.`, 'error'); return; }
          faltantes.push({ imeis });
        } else {
          const cantidad = Number(acciones.querySelector(`.tr-falta-cant[data-i="${chk.dataset.i}"]`).value);
          if (!cantidad || cantidad < 1) { mostrarMensaje(root, `Indica cuánto no llegó de ${l.nombreProducto}.`, 'error'); return; }
          faltantes.push({ codpro: l.codpro, cantidad });
        }
      }
      const comentario = document.getElementById('tr-comentario').value.trim();
      if (faltantes.length > 0 && !comentario) { mostrarMensaje(root, 'Escribe en el comentario qué pasó con lo que no llegó.', 'error'); return; }
      e.target.disabled = true;
      try {
        await api('POST', `/api/traspasos/${id}/recibir`, { faltantes, comentario: comentario || null });
        refrescar(faltantes.length ? 'Recepción registrada con faltantes.' : 'Mercancía recibida: ya está en tu inventario.');
      } catch (err) { fallo(err, e.target); }
    };
  }

  // ── Atender una solicitud (la tienda que surte) ──
  if (!esEnvio && abierto && soyDestino) {
    const equipos = lineas.filter(l => esEquipoTipo(l.tipoProducto));
    let catalogo = [];
    if (equipos.length > 0) {
      try { catalogo = await api('GET', `/api/equipos/tienda/${t.codtiDestino}/articulos?conUnidades=true`); }
      catch { /* se avisa abajo */ }
    }
    acciones.insertAdjacentHTML('beforeend', `
      <div class="tarjeta">
        <h2 style="margin-top:0;">Atender solicitud</h2>
        <div class="ayuda">Acepta para enviar lo pedido${equipos.length ? ' (elige qué equipos mandas)' : ''}, o recházala con un motivo.</div>
        ${equipos.map((l, i) => {
          const prod = catalogo.find(a => a.idprodmaster === l.idprodmaster);
          const unidades = prod?.unidades || [];
          return `<div style="border-top:1px solid var(--gris-claro); padding:10px 0;">
            <div><strong>${escapar(l.nombreProducto)}</strong> — elige ${Number(l.cantidad)} equipo(s)</div>
            ${unidades.length === 0 ? '<div class="mensaje error">No hay equipos disponibles en tu inventario.</div>' : unidades.map(u => `
              <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
                <input type="checkbox" class="tr-imei" data-id="${l.idprodmaster}" value="${escapar(u.imei)}" style="width:auto;"> ${escapar(u.imei)}${u.condicion && u.condicion !== 'NUEVO' ? ' · ' + escapar(nombreCondicionEquipo(u.condicion)) : ''}
              </label>`).join('')}
          </div>`;
        }).join('')}
        <button id="tr-aceptar" class="btn btn-verde" style="margin-top:6px;">${ic('check')} Aceptar y enviar</button>
        <label style="margin-top:12px;">Motivo (solo si la rechazas)</label>
        <textarea id="tr-motivo" placeholder="Por qué no se puede surtir"></textarea>
        <button id="tr-rechazar" class="btn btn-rojo">${ic('x')} Rechazar</button>
      </div>`);
    document.getElementById('tr-aceptar').onclick = async (e) => {
      const elegidos = [];
      for (const l of equipos) {
        const imeis = [...acciones.querySelectorAll(`.tr-imei[data-id="${l.idprodmaster}"]:checked`)].map(x => x.value);
        if (imeis.length !== Number(l.cantidad)) { mostrarMensaje(root, `De ${l.nombreProducto} debes elegir exactamente ${Number(l.cantidad)} equipo(s).`, 'error'); return; }
        elegidos.push({ idprodmaster: l.idprodmaster, imeis });
      }
      if (!confirm('¿Aceptar y enviar? El stock sale de tu inventario.')) return;
      e.target.disabled = true;
      try {
        const envio = await api('POST', `/api/traspasos/${id}/aceptar`, { equipos: elegidos });
        mostrarMensaje(root, `Solicitud aceptada. Se creó el envío #${envio.folio || envio.idtraspaso}.`, 'ok');
        setTimeout(() => navegar('#/traspaso/' + envio.idtraspaso), 1000);
      } catch (err) { fallo(err, e.target); }
    };
    document.getElementById('tr-rechazar').onclick = async (e) => {
      const motivo = document.getElementById('tr-motivo').value.trim();
      if (!motivo) { mostrarMensaje(root, 'Escribe el motivo del rechazo.', 'error'); return; }
      e.target.disabled = true;
      try {
        await api('POST', `/api/traspasos/${id}/rechazar`, { motivo });
        refrescar('Solicitud rechazada.');
      } catch (err) { fallo(err, e.target); }
    };
  }

  // ── Anular (quien lo creó, mientras no se resuelva) ──
  if (abierto && soyOrigen && !SUPERIOR.includes(s.rol)) {
    acciones.insertAdjacentHTML('beforeend', `
      <div class="tarjeta">
        <button id="tr-anular" class="btn btn-rojo">${ic('ban')} Anular ${esEnvio ? 'envío' : 'solicitud'}</button>
        <div class="ayuda">${esEnvio ? 'La mercancía vuelve a tu inventario.' : 'La tienda ya no la verá como pendiente.'}</div>
      </div>`);
    document.getElementById('tr-anular').onclick = async (e) => {
      if (!confirm(`¿Anular ${esEnvio ? 'este envío' : 'esta solicitud'}?`)) return;
      e.target.disabled = true;
      try {
        await api('POST', `/api/traspasos/${id}/anular`);
        refrescar('Traspaso anulado.');
      } catch (err) { fallo(err, e.target); }
    };
  }

  // ── Reiniciar (administrador): una solicitud aceptada o rechazada, desde ella o desde su envío ──
  if (SUPERIOR.includes(s.rol) && t.activo && (esEnvio ? t.idtraspasoRef != null : !abierto)) {
    acciones.insertAdjacentHTML('beforeend', `
      <div class="tarjeta">
        <button id="tr-reiniciar" class="btn btn-ambar">${ic('rotate-ccw')} Reiniciar solicitud</button>
        <div class="ayuda">Para corregir un error: la mercancía que se movió regresa y la solicitud queda como nueva, para atenderla otra vez.</div>
      </div>`);
    document.getElementById('tr-reiniciar').onclick = async (e) => {
      if (!confirm('¿Reiniciar la solicitud? Se revierte lo que ya se movió, si la otra tienda no lo ha usado.')) return;
      e.target.disabled = true;
      try {
        const sol = await api('POST', `/api/traspasos/${id}/reabrir`);
        mostrarMensaje(root, 'Solicitud reiniciada: vuelve a estar por atender.', 'ok');
        setTimeout(() => { if (sol.idtraspaso === t.idtraspaso) pantallaTraspasoDetalle(id); else navegar('#/traspaso/' + sol.idtraspaso); }, 900);
      } catch (err) { fallo(err, e.target); }
    };
  }

  // ── Cancelar (administrador): en cualquier estado ──
  if (SUPERIOR.includes(s.rol) && t.activo) {
    acciones.insertAdjacentHTML('beforeend', `
      <div class="tarjeta">
        <button id="tr-cancelar" class="btn btn-rojo">${ic('ban')} Cancelar traspaso</button>
        <div class="ayuda">Deshace lo que se haya movido y lo deja anulado${t.idtraspasoRef != null || !esEnvio ? ', junto con su solicitud o envío' : ''}. No se puede recuperar.</div>
      </div>`);
    document.getElementById('tr-cancelar').onclick = async (e) => {
      if (!confirm('¿Cancelar este traspaso? La mercancía que se movió regresa, si la otra tienda no la ha usado.')) return;
      e.target.disabled = true;
      try {
        await api('POST', `/api/traspasos/${id}/cancelar`);
        refrescar('Traspaso cancelado.');
      } catch (err) { fallo(err, e.target); }
    };
  }
}

/** Nuevo envío ("envio") o nueva solicitud ("solicitud"). */
async function pantallaTraspasoNuevo(tipo) {
  const s = Sesion.obtener();
  if (!Sesion.tiene('TRASPASOS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar traspasos.</div>'; return; }
  const esEnvio = tipo !== 'solicitud';

  root.innerHTML = `
    ${cabeceraPantalla(esEnvio ? ic('cloud-upload') + ' Enviar mercancía' : ic('inbox') + ' Pedir mercancía', esEnvio ? 'Manda productos a otra sucursal' : 'Pide productos a otra sucursal')}
    <div id="tn-tienda"></div>
    <label class="obligatorio" style="margin-top:8px;">${esEnvio ? 'Enviar a' : 'Pedir a'}</label>
    <select id="tn-otra"><option>Cargando...</option></select>
    <div class="ayuda">${esEnvio
      ? 'El stock sale de tu inventario al enviar; la otra tienda lo confirma cuando lo recibe.'
      : 'La otra tienda revisa tu solicitud y te envía lo que acepte.'}</div>
    <h2>Productos</h2>
    <div class="buscador"><input id="tn-buscar" placeholder="Buscar por nombre, código o IMEI..." disabled></div>
    <div id="tn-resultados"></div>
    <h2>${esEnvio ? 'A enviar' : 'A pedir'}</h2>
    <div id="tn-lineas"><div class="vacio">Busca y toca un producto para agregarlo.</div></div>
    <button id="tn-guardar" class="btn btn-verde" style="margin-top:10px;">${esEnvio ? ic('cloud-upload') + ' Enviar' : ic('inbox') + ' Enviar solicitud'}</button>
    <button class="btn btn-gris" onclick="navegar('#/traspasos')" style="margin-top:8px;">Cancelar</button>`;

  let tiendas = [];
  try { tiendas = await api('GET', '/api/tiendas'); } catch { /* se avisa abajo */ }
  let miCodti = await dibujarSelectorSucursal(document.getElementById('tn-tienda'), s, (c) => { miCodti = c; llenarOtras(); cargarCatalogo(); });
  const selOtra = document.getElementById('tn-otra');
  let catalogo = [];
  let lineas = [];   // { p, cantidad, imeis }

  function llenarOtras() {
    const otras = tiendas.filter(t => t.codti !== miCodti);
    selOtra.innerHTML = otras.length ? otras.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('') : '<option value="">(sin otras sucursales)</option>';
  }
  /** El catálogo sale de la tienda que tiene la mercancía: la propia en un envío, la otra en una solicitud. */
  async function cargarCatalogo() {
    lineas = []; dibujarLineas();
    document.getElementById('tn-resultados').innerHTML = '';
    const buscar = document.getElementById('tn-buscar');
    const fuente = esEnvio ? miCodti : Number(selOtra.value);
    if (!fuente) { buscar.disabled = true; return; }
    buscar.disabled = true; buscar.placeholder = 'Cargando productos...';
    try {
      catalogo = (await catalogoConEquipos(fuente)).filter(p => p.tipo !== 'SERVICIO');
      buscar.disabled = false; buscar.placeholder = 'Buscar por nombre, código o IMEI...';
    } catch (err) {
      buscar.placeholder = err.network ? 'Sin conexión con el servidor' : 'No se pudo cargar el catálogo';
    }
  }
  selOtra.onchange = () => { if (!esEnvio) cargarCatalogo(); };
  llenarOtras();
  await cargarCatalogo();

  document.getElementById('tn-buscar').addEventListener('input', (e) => {
    const q = e.target.value.trim();
    const cont = document.getElementById('tn-resultados');
    // Un IMEI o serie escaneado (o escrito completo) se agrega solo, sin buscarlo después en la lista de unidades
    const leido = q.replace(/[\s-]/g, '').toUpperCase();
    if (leido.length >= 5) {
      for (const p of catalogo) {
        const u = (p.imeisDisponibles || []).find(x => String(x.imei).toUpperCase() === leido);
        if (!u) continue;
        let l = lineas.find(x => x.p.codpro === p.codpro);
        if (!l) { l = { p, cantidad: 1, imeis: [] }; lineas.push(l); }
        if (!l.imeis.includes(u.imei)) l.imeis.push(u.imei);
        dibujarLineas();
        cont.innerHTML = '';
        e.target.value = '';
        return;
      }
    }
    if (q.length < 2) { cont.innerHTML = ''; return; }
    const encontrados = filtrarProductos(catalogo, q).slice(0, 15);
    cont.innerHTML = encontrados.length === 0 ? '<div class="vacio">Sin resultados.</div>' : encontrados.map(p => `
      <div class="orden-item" data-codpro="${escapar(p.codpro)}">
        <div class="orden-cab"><span class="orden-folio">${TIPO_ICONO[p.tipo] || ''} ${escapar(p.nombreProductoMaster)}</span>
          <span style="font-weight:700;">Stock: ${p.tipo === 'SERVICIO' ? '∞' : Number(p.stock)}</span></div>
        <div class="orden-cliente">${p.esEquipo ? 'Equipos' : escapar(p.codpro)}</div>
      </div>`).join('');
    cont.querySelectorAll('.orden-item').forEach(el => el.onclick = () => {
      const p = catalogo.find(x => x.codpro === el.dataset.codpro);
      if (!lineas.some(l => l.p.codpro === p.codpro)) lineas.push({ p, cantidad: 1, imeis: [] });
      dibujarLineas();
      cont.innerHTML = ''; document.getElementById('tn-buscar').value = '';
    });
  });

  // El escáner teclea el código y manda Enter: cada lectura de un artículo suma una pieza
  document.getElementById('tn-buscar').addEventListener('keydown', (e) => {
    if (e.key !== 'Enter') return;
    e.preventDefault();
    const leido = e.target.value.trim().toUpperCase();
    if (!leido) return;
    const p = catalogo.find(x => !x.esEquipo && !esEquipoTipo(x.tipo) && String(x.codpro).toUpperCase() === leido);
    if (!p) return;
    const l = lineas.find(x => x.p.codpro === p.codpro);
    const total = (l ? Number(l.cantidad) || 0 : 0) + 1;
    e.target.value = '';
    document.getElementById('tn-resultados').innerHTML = '';
    if (total > Number(p.stock)) {
      mostrarMensaje(root, `${p.nombreProductoMaster}: solo hay ${Number(p.stock)} en existencia.`, 'error');
      return;
    }
    if (l) l.cantidad = total; else lineas.push({ p, cantidad: 1, imeis: [] });
    dibujarLineas();
  });

  // Juntos los del mismo modelo (el nombre sin el color), en orden alfabético y de mayor a menor cantidad, como los ordena el servidor
  function ordenarLineas() {
    const modeloDe = (p) => {
      const nombre = String(p.nombreProductoMaster || '').trim(), color = String(p.color?.nombre || '').trim();
      return color && nombre.toLowerCase().endsWith(' ' + color.toLowerCase()) ? nombre.slice(0, -color.length).trim() : nombre;
    };
    const piezas = (l) => esEquipoTipo(l.p.tipo) ? l.imeis.length : Number(l.cantidad) || 0;
    const alfabetico = (a, b) => a.localeCompare(b, 'es', { sensitivity: 'base' });
    lineas.sort((a, b) => alfabetico(modeloDe(a.p), modeloDe(b.p)) || piezas(b) - piezas(a)
      || alfabetico(String(a.p.nombreProductoMaster), String(b.p.nombreProductoMaster)));
  }

  function dibujarLineas() {
    const cont = document.getElementById('tn-lineas');
    if (lineas.length === 0) { cont.innerHTML = '<div class="vacio">Busca y toca un producto para agregarlo.</div>'; return; }
    ordenarLineas();
    cont.innerHTML = lineas.map((l, i) => `
      <div class="orden-item">
        <div class="orden-cab">
          <span class="orden-folio">${escapar(l.p.nombreProductoMaster)}</span>
          <button class="btn btn-rojo btn-chico tn-quitar" data-i="${i}">Quitar</button>
        </div>
        <div class="orden-cliente">${l.p.esEquipo ? 'Equipos' : escapar(l.p.codpro)} · ${l.p.esEquipo ? 'Disponibles' : 'Stock'}: ${Number(l.p.stock)}</div>
        ${esEquipoTipo(l.p.tipo)
          ? `<div class="ayuda" style="margin-top:6px;">${esEnvio ? 'Elige los equipos que viajan:' : 'Elige los equipos que pides (quien surte puede cambiarlos al aceptar):'}</div><div style="margin-top:2px;">${(l.p.imeisDisponibles || []).map(u => `
              <label style="display:flex; align-items:center; gap:8px; font-weight:400; text-transform:none;">
                <input type="checkbox" class="tn-imei" data-i="${i}" value="${escapar(u.imei)}" ${l.imeis.includes(u.imei) ? 'checked' : ''} style="width:auto;"> ${escapar(u.imei)}${u.condicion && u.condicion !== 'NUEVO' ? ' · ' + escapar(nombreCondicionEquipo(u.condicion)) : ''}
              </label>`).join('')}</div>`
          : `<div class="fila" style="margin-top:8px; align-items:center;">
              <label style="margin:0;">Cantidad</label>
              <input type="number" class="tn-cant" data-i="${i}" min="1" max="${Number(l.p.stock)}" step="1" value="${l.cantidad}" style="width:100px;">
            </div>`}
      </div>`).join('');
    cont.querySelectorAll('.tn-quitar').forEach(b => b.onclick = () => { lineas.splice(Number(b.dataset.i), 1); dibujarLineas(); });
    cont.querySelectorAll('.tn-cant').forEach(inp => inp.oninput = () => { lineas[Number(inp.dataset.i)].cantidad = Number(inp.value); });
    cont.querySelectorAll('.tn-imei').forEach(chk => chk.onchange = () => {
      const l = lineas[Number(chk.dataset.i)];
      l.imeis = chk.checked ? [...l.imeis, chk.value] : l.imeis.filter(x => x !== chk.value);
    });
  }

  document.getElementById('tn-guardar').onclick = async (e) => {
    const otra = Number(selOtra.value);
    if (!otra) { mostrarMensaje(root, 'Elige la otra sucursal.', 'error'); return; }
    if (miCodti == null) { mostrarMensaje(root, 'No se pudo determinar tu sucursal.', 'error'); return; }
    if (lineas.length === 0) { mostrarMensaje(root, 'Agrega al menos un producto.', 'error'); return; }
    const detalle = [];
    for (const l of lineas) {
      if (esEquipoTipo(l.p.tipo)) {
        if (l.imeis.length === 0) { mostrarMensaje(root, `Elige los equipos que ${esEnvio ? 'envías' : 'pides'} de ${l.p.nombreProductoMaster}.`, 'error'); return; }
        // un envío manda las unidades; una solicitud pide el artículo con las unidades que se quieren
        detalle.push(esEnvio ? { cantidad: l.imeis.length, imeis: l.imeis } : { idprodmaster: l.p.idProductoMaster, cantidad: l.imeis.length, imeis: l.imeis });
      } else {
        if (!l.cantidad || l.cantidad < 1 || l.cantidad > Number(l.p.stock)) {
          mostrarMensaje(root, `La cantidad de ${l.p.nombreProductoMaster} debe estar entre 1 y ${Number(l.p.stock)}.`, 'error'); return;
        }
        // un equipo se pide por su artículo (cantidad); un accesorio, por su código
        detalle.push(l.p.esEquipo ? { idprodmaster: l.p.idProductoMaster, cantidad: l.cantidad } : { codpro: l.p.codpro, cantidad: l.cantidad });
      }
    }
    // En un envío, "origen" es quien manda; en una solicitud, quien pide (y recibe). La otra tienda va como destino.
    const payload = { codtiOrigen: miCodti, codtiDestino: otra, lineas: detalle };
    e.target.disabled = true;
    e.target.innerHTML = '<span class="spinner"></span> Enviando...';
    try {
      const t = await api('POST', esEnvio ? '/api/traspasos/envios' : '/api/traspasos/solicitudes', payload);
      mostrarMensaje(root, `${esEnvio ? 'Envío' : 'Solicitud'} #${t.folio || t.idtraspaso} creado.`, 'ok');
      setTimeout(() => navegar('#/traspaso/' + t.idtraspaso), 900);
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor: no se guardó.' : err.message, 'error');
      e.target.disabled = false;
      e.target.innerHTML = esEnvio ? ic('cloud-upload') + ' Enviar' : ic('inbox') + ' Enviar solicitud';
    }
  };
}

/** Lo que faltó en envíos ya recibidos y sigue sin resolver. */
async function pantallaFaltantes() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('TRASPASOS')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para manejar traspasos.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('triangle-alert') + ' Faltantes', 'Mercancía que no llegó completa en un traspaso')}
    <div class="ayuda">Mercancía que salió de una tienda y no llegó completa a la otra. Cada faltante se resuelve: llegó tarde, regresó al origen o se da de baja.</div>
    <div id="fa-lista" style="margin-top:10px;"><div class="vacio">Cargando...</div></div>
    <button class="btn btn-gris" onclick="navegar('#/traspasos')" style="margin-top:10px;">Volver</button>`;
  const superior = SUPERIOR.includes(s.rol);

  async function cargar() {
    const cont = document.getElementById('fa-lista');
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    let lista;
    try {
      lista = await api('GET', '/api/traspasos/faltantes' + (superior ? '' : `?codti=${s.codti}`));
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
      return;
    }
    if (lista.length === 0) { cont.innerHTML = '<div class="vacio">No hay faltantes por resolver.</div>'; return; }
    cont.innerHTML = lista.map(f => {
      const puedeTarde = superior || s.codti === f.codtiDestino;
      const puedeReintegro = superior || s.codti === f.codtiOrigen;
      return `
      <div class="tarjeta" data-id="${f.iddetalle}">
        <div class="orden-cab">
          <span class="orden-folio">${escapar(f.nombreProducto)}</span>
          <span class="pastilla error">Faltan ${Number(f.pendiente)}</span>
        </div>
        <div class="ayuda">${escapar(f.codpro)}${f.imei ? ' · IMEI ' + escapar(f.imei) : ''} · Traspaso <span class="enlace" onclick="navegar('#/traspaso/${f.idtraspaso}')">#${f.folio || f.idtraspaso}</span></div>
        <div class="ayuda">${escapar(f.nombreTiendaOrigen)} → ${escapar(f.nombreTiendaDestino)} · Enviadas ${Number(f.cantidadEnviada)}, recibidas ${Number(f.cantidadRecibida)}</div>
        ${f.comentarioRecepcion ? `<div class="ayuda">Comentario: ${escapar(f.comentarioRecepcion)}</div>` : ''}
        ${(f.historial || []).map(h => `<div class="historial-meta">${escapar(h.accion)}${h.cantidad ? ' ×' + Number(h.cantidad) : ''} · ${escapar(h.usuario || '')} · ${formatoFecha(h.fecha)}${h.nota ? ' — ' + escapar(h.nota) : ''}</div>`).join('')}
        <label>Cantidad a resolver</label>
        <input type="number" class="fa-cant" min="1" max="${Number(f.pendiente)}" value="${Number(f.pendiente)}" ${f.imei ? 'disabled' : ''} style="width:100px;">
        <label>Nota</label>
        <input class="fa-nota" placeholder="Opcional (obligatoria para dar de baja)">
        <div class="grupo-botones" style="margin-top:8px;">
          ${puedeTarde ? '<button class="btn btn-verde btn-chico fa-accion" data-accion="RECIBIDO_TARDE">' + ic('package') + ' Llegó tarde</button>' : ''}
          ${puedeReintegro ? '<button class="btn btn-azul btn-chico fa-accion" data-accion="REINTEGRADO_ORIGEN">' + ic('undo-2') + ' Regresó al origen</button>' : ''}
          ${superior ? '<button class="btn btn-rojo btn-chico fa-accion" data-accion="BAJA">' + ic('trash-2') + ' Dar de baja</button>' : ''}
        </div>
      </div>`;
    }).join('');
    cont.querySelectorAll('.fa-accion').forEach(btn => btn.onclick = async () => {
      const tarjeta = btn.closest('.tarjeta');
      const accion = btn.dataset.accion;
      const nota = tarjeta.querySelector('.fa-nota').value.trim();
      const cantidad = Number(tarjeta.querySelector('.fa-cant').value);
      if (accion === 'BAJA' && !nota) { mostrarMensaje(root, 'Para dar de baja escribe una nota (qué se perdió o dañó).', 'error'); return; }
      if (!confirm(accion === 'BAJA' ? '¿Dar de baja esta mercancía? No se puede deshacer.' : '¿Registrar esta resolución?')) return;
      btn.disabled = true;
      try {
        await api('POST', `/api/traspasos/faltantes/${tarjeta.dataset.id}/resolver`, { accion, cantidad, nota: nota || null });
        mostrarMensaje(root, 'Faltante resuelto.', 'ok');
        cargar();
      } catch (err) {
        mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
        btn.disabled = false;
      }
    });
  }
  cargar();
}

// ── Notificaciones ───────────────────────────────────────────────────────

// El sonido y el recuadro de un aviso nuevo. El navegador solo deja sonar después de que la persona tocó la pantalla alguna vez:
// por eso el audio se «desbloquea» con el primer toque o tecla.
let ctxAudio = null;
function sonidoActivado() { try { return localStorage.getItem('skycel-sonido-avisos') !== 'no'; } catch { return true; } }
function desbloquearAudio() {
  try {
    ctxAudio = ctxAudio || new (window.AudioContext || window.webkitAudioContext)();
    if (ctxAudio.state === 'suspended') ctxAudio.resume();
  } catch { /* sin audio en este navegador */ }
}
['pointerdown', 'keydown'].forEach(ev => document.addEventListener(ev, desbloquearAudio, { passive: true }));
const SONIDOS_AVISO = { campana: 'Campana', cristal: 'Cristal', suave: 'Suave (marimba)', dindon: 'Din-don', ok: 'OK' };
function sonidoTipo() {
  let t = 'campana';
  try { t = localStorage.getItem('skycel-sonido-tipo') || 'campana'; } catch { /* sin almacenamiento */ }
  return SONIDOS_AVISO[t] ? t : 'campana';
}
function sonidoAviso(siempre, tipo) {
  if (!siempre && !sonidoActivado()) return;
  try {   // los mismos sonidos que JSystem (archivos WAV); si no cargan, la campanita sintetizada de abajo
    const audio = new Audio('sonidos/' + (tipo || sonidoTipo()) + '.wav');
    audio.volume = 1;
    audio.play().catch(() => sonidoSintetico());
    return;
  } catch { /* sigue con la sintética */ }
  sonidoSintetico();
}
function sonidoSintetico() {
  try {
    desbloquearAudio();
    if (!ctxAudio || ctxAudio.state !== 'running') return;
    const nota = (hz, ini, dur) => {
      const t0 = ctxAudio.currentTime + ini;
      const o = ctxAudio.createOscillator(), g = ctxAudio.createGain();
      o.type = 'sine'; o.frequency.value = hz;
      g.gain.setValueAtTime(0.0001, t0);
      g.gain.exponentialRampToValueAtTime(0.35, t0 + 0.02);
      g.gain.exponentialRampToValueAtTime(0.0001, t0 + dur);
      o.connect(g); g.connect(ctxAudio.destination);
      o.start(t0); o.stop(t0 + dur + 0.05);
    };
    nota(987.77, 0, 0.18);    // si
    nota(1318.51, 0.16, 0.6); // mi
  } catch { /* si no suena, el aviso igual se ve */ }
}
function recuadroAviso(titulo) {
  const viejo = document.getElementById('aviso-vivo');
  if (viejo) viejo.remove();
  const d = document.createElement('div');
  d.id = 'aviso-vivo';
  d.className = 'aviso-vivo';
  d.innerHTML = `<strong>Aviso nuevo</strong><span>${escapar(titulo || '')}</span>`;
  d.onclick = () => { d.remove(); navegar('#/notificaciones'); };
  document.body.appendChild(d);
  setTimeout(() => d.remove(), 8000);
}

let ultimoIdAviso = -1;   // el aviso más nuevo que ya se conocía (-1: aún no se ha revisado)
async function actualizarBadgeNotificaciones() {
  const badge = document.getElementById('notif-badge');
  if (!badge) return;
  const s = Sesion.obtener();
  if (!s) { badge.classList.add('oculto'); ultimoIdAviso = -1; document.title = TITULO_BASE; return; }
  try {
    const lista = await api('GET', '/api/notificaciones');
    const n = lista.length;
    const masNuevo = lista.reduce((m, x) => (m && m.idnotificacion > x.idnotificacion ? m : x), null);
    const id = masNuevo ? masNuevo.idnotificacion : 0;
    const nuevo = ultimoIdAviso >= 0 && id > ultimoIdAviso;
    ultimoIdAviso = Math.max(ultimoIdAviso, id);
    if (n > 0) { badge.textContent = n > 9 ? '9+' : String(n); badge.classList.remove('oculto'); }
    else badge.classList.add('oculto');
    document.title = n > 0 ? '(' + n + ') ' + TITULO_BASE : TITULO_BASE;
    if (nuevo) { sonidoAviso(); recuadroAviso(masNuevo.titulo); }
  } catch { /* sin conexión: se deja como estaba */ }
}
const TITULO_BASE = document.title;
setInterval(actualizarBadgeNotificaciones, 20000);
document.addEventListener('visibilitychange', () => { if (!document.hidden) actualizarBadgeNotificaciones(); });

async function pantallaNotificaciones() {
  root.innerHTML = `
    ${cabeceraPantalla(ic('bell') + ' Notificaciones', 'Avisos del sistema para ti')}
    <div class="segmentado">
      <button id="nt-seg-pendientes" class="activo">Pendientes</button>
      <button id="nt-seg-todas">Todas</button>
    </div>
    <div class="grupo-botones" style="margin:10px 0;">
      <button id="nt-marcar-todas" class="btn btn-gris btn-chico">Marcar todas como leídas</button>
      <label style="display:inline-flex;align-items:center;gap:6px;margin:0 0 0 8px;"><input type="checkbox" style="width:auto;" id="nt-sonido" ${sonidoActivado() ? 'checked' : ''}> Sonido al llegar un aviso</label>
      <select id="nt-sonido-tipo" style="width:auto;">${Object.entries(SONIDOS_AVISO).map(([k, v]) => `<option value="${k}" ${k === sonidoTipo() ? 'selected' : ''}>${v}</option>`).join('')}</select>
    </div>
    <div id="nt-lista"><div class="vacio">Cargando...</div></div>`;

  let soloPendientes = true;
  const segPend = document.getElementById('nt-seg-pendientes');
  const segTodas = document.getElementById('nt-seg-todas');
  segPend.onclick = () => { soloPendientes = true; segPend.classList.add('activo'); segTodas.classList.remove('activo'); cargar(); };
  segTodas.onclick = () => { soloPendientes = false; segTodas.classList.add('activo'); segPend.classList.remove('activo'); cargar(); };

  document.getElementById('nt-sonido').onchange = (e) => {
    try { localStorage.setItem('skycel-sonido-avisos', e.target.checked ? 'si' : 'no'); } catch { /* sin almacenamiento: vale hasta recargar */ }
    document.getElementById('nt-sonido-tipo').disabled = !e.target.checked;
    if (e.target.checked) sonidoAviso(true);   // para escuchar cómo suena
  };
  const selTipo = document.getElementById('nt-sonido-tipo');
  selTipo.disabled = !sonidoActivado();
  selTipo.onchange = () => {
    try { localStorage.setItem('skycel-sonido-tipo', selTipo.value); } catch { /* vale hasta recargar */ }
    sonidoAviso(true, selTipo.value);   // se escucha al elegirlo
  };

  document.getElementById('nt-marcar-todas').onclick = async (e) => {
    e.target.disabled = true;
    try {
      await api('PATCH', '/api/notificaciones/leer-todas');
      actualizarBadgeNotificaciones();
      cargar();
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
    }
    e.target.disabled = false;
  };

  async function cargar() {
    const cont = document.getElementById('nt-lista');
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    try {
      const lista = await api('GET', '/api/notificaciones' + (soloPendientes ? '' : '?todas=true'));
      if (lista.length === 0) {
        cont.innerHTML = `<div class="vacio">${soloPendientes ? 'No tienes notificaciones pendientes.' : 'Sin notificaciones.'}</div>`;
        return;
      }
      cont.innerHTML = lista.map(n => `
        <div class="notif-item ${n.leida ? '' : 'sin-leer'}" data-id="${n.idnotificacion}" data-ruta="${n.ruta ? escapar(n.ruta) : ''}">
          <div class="notif-titulo">${!n.leida ? '<span class="notif-punto"></span>' : ''}${escapar(n.titulo)}</div>
          <div class="ayuda">${formatoFecha(n.fechaCreacion)}</div>
        </div>`).join('');
      cont.querySelectorAll('.notif-item').forEach(el => el.onclick = async () => {
        const id = el.dataset.id;
        const ruta = el.dataset.ruta;
        try { await api('PATCH', `/api/notificaciones/${id}/leer`); actualizarBadgeNotificaciones(); } catch { /* si falla, igual navega */ }
        if (ruta) navegar(ruta);
        else cargar();
      });
      // Un aviso que ya se mostró cuenta como leído: se marca en el servidor para que no vuelva a salir como pendiente en el otro
      // equipo (la computadora, el celular). Aquí siguen resaltados hasta que se recargue la lista; solo se marcan los que se vieron.
      const vistos = lista.filter(n => !n.leida).map(n => n.idnotificacion);
      if (vistos.length > 0) {
        api('PATCH', '/api/notificaciones/leer-varias', vistos).then(actualizarBadgeNotificaciones).catch(() => { /* sin conexión: se marcan la próxima vez */ });
      }
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }
  cargar();
}

// ── Ajustes ──────────────────────────────────────────────────────────────

function pantallaAjustes() {
  root.innerHTML = `
    ${cabeceraPantalla(ic('settings') + ' Ajustes', 'Tu contraseña, las formas de pago y el logo del negocio')}
    <div class="tarjeta">
      <h2 style="margin-top:0;">Cambiar mi contraseña</h2>
      <label class="obligatorio">Contraseña actual</label>
      <input id="aj-actual" type="password" autocomplete="current-password">
      <label class="obligatorio">Contraseña nueva</label>
      <input id="aj-nueva" type="password" autocomplete="new-password">
      <label class="obligatorio">Confirmar contraseña nueva</label>
      <input id="aj-confirmar" type="password" autocomplete="new-password">
      <div class="ayuda">Al menos 8 caracteres.</div>
      <button id="aj-guardar" class="btn btn-verde">Guardar</button>
    </div>
    ${Sesion.tiene('NEGOCIO_CONFIG') ? `
    <div class="tarjeta">
      <h2 style="margin-top:0;">Formas de pago</h2>
      <label class="casilla"><input type="checkbox" id="aj-tarjeta" disabled> El negocio acepta pagos con tarjeta</label>
      <div class="ayuda">Por ahora solo se cobra en efectivo o por transferencia. Mientras no se acepte, la tarjeta no aparece al cobrar y el servidor rechaza una venta con tarjeta.</div>
      <button id="aj-tarjeta-guardar" class="btn btn-verde btn-chico" disabled>Guardar</button>
    </div>
    <div class="tarjeta">
      <h2 style="margin-top:0;">Logo del negocio</h2>
      <div class="logo-vista"><div id="aj-logo-prev" class="logo-previa ${LOGO.tiene ? 'con-imagen' : ''}">${logoHtml()}</div></div>
      <div class="ayuda">Imagen PNG o JPEG de hasta 2 MB (mejor cuadrada y con fondo transparente). Se ve en el acceso, el encabezado y el menú de la web y en JSystem.</div>
      <input id="aj-logo-archivo" type="file" accept="image/png,image/jpeg" class="oculto">
      <div class="grupo-botones">
        <button id="aj-logo-cambiar" class="btn btn-azul btn-chico">${ic('cloud-upload')} Cambiar logo</button>
        <button id="aj-logo-quitar" class="btn btn-gris btn-chico" ${LOGO.tiene ? '' : 'disabled'}>Quitar logo</button>
      </div>
    </div>` : ''}`;

  if (Sesion.tiene('NEGOCIO_CONFIG')) {
    // Formas de pago: el servidor guarda los datos del negocio completos, así que se manda lo que ya había con el cambio
    (async () => {
      const chk = document.getElementById('aj-tarjeta'), btn = document.getElementById('aj-tarjeta-guardar');
      let negocio;
      try { negocio = await api('GET', '/api/configuracion/negocio'); } catch { return; }
      chk.checked = !!negocio.aceptaTarjeta; chk.disabled = false; btn.disabled = false;
      btn.onclick = async () => {
        btn.disabled = true;
        try {
          const guardado = await api('PUT', '/api/configuracion/negocio', { ...negocio, aceptaTarjeta: chk.checked });
          negocio = guardado || negocio;
          negocioTarjetaCache = !!chk.checked;
          mostrarMensaje(root, chk.checked ? 'Ahora se acepta la tarjeta.' : 'La tarjeta quedó desactivada.', 'ok');
        } catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
        btn.disabled = false;
      };
    })();
    const archivo = document.getElementById('aj-logo-archivo');
    const refrescar = async () => {
      await cargarLogo();
      aplicarLogoEnPantalla();
      const prev = document.getElementById('aj-logo-prev');
      prev.classList.toggle('con-imagen', LOGO.tiene);
      prev.innerHTML = logoHtml();
      document.getElementById('aj-logo-quitar').disabled = !LOGO.tiene;
    };
    document.getElementById('aj-logo-cambiar').onclick = () => archivo.click();
    archivo.onchange = async () => {
      const f = archivo.files[0];
      archivo.value = '';
      if (!f) return;
      if (!/^image\/(png|jpeg)$/.test(f.type)) { mostrarMensaje(root, 'Elige una imagen PNG o JPEG.', 'error'); return; }
      if (f.size > 2 * 1024 * 1024) { mostrarMensaje(root, 'La imagen pesa más de 2 MB. Elige una más ligera.', 'error'); return; }
      try {
        const r = await fetch('/api/configuracion/logo', { method: 'PUT', headers: { 'Content-Type': f.type, Authorization: 'Bearer ' + Sesion.obtener().token }, body: f });
        if (!r.ok) { const j = await r.json().catch(() => ({})); throw new Error(j.title || j.message || 'No se pudo guardar el logo.'); }
        await refrescar();
        mostrarMensaje(root, 'Logo actualizado.', 'ok');
      } catch (err) { mostrarMensaje(root, err.message === 'Failed to fetch' ? 'Sin conexión con el servidor.' : err.message, 'error'); }
    };
    document.getElementById('aj-logo-quitar').onclick = async () => {
      if (!confirm('¿Quitar el logo? Se volverá a ver el ícono de siempre.')) return;
      try {
        await api('DELETE', '/api/configuracion/logo');
        await refrescar();
        mostrarMensaje(root, 'Logo quitado.', 'ok');
      } catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); }
    };
  }

  document.getElementById('aj-guardar').onclick = async (e) => {
    const actual = document.getElementById('aj-actual').value;
    const nueva = document.getElementById('aj-nueva').value;
    const confirmar = document.getElementById('aj-confirmar').value;
    if (!actual || !nueva) { mostrarMensaje(root, 'Completa los dos campos de contraseña.', 'error'); return; }
    if (nueva.length < 8) { mostrarMensaje(root, 'La contraseña nueva debe tener al menos 8 caracteres.', 'error'); return; }
    if (nueva !== confirmar) { mostrarMensaje(root, 'La confirmación no coincide con la contraseña nueva.', 'error'); return; }

    e.target.disabled = true;
    e.target.innerHTML = '<span class="spinner"></span> Guardando...';
    try {
      await api('PATCH', '/api/usuarios/mi-password', { passwordActual: actual, passwordNueva: nueva });
      mostrarMensaje(root, 'Contraseña actualizada.', 'ok');
      document.getElementById('aj-actual').value = '';
      document.getElementById('aj-nueva').value = '';
      document.getElementById('aj-confirmar').value = '';
    } catch (err) {
      mostrarMensaje(root, err.network ? 'Sin conexión con el servidor: esta acción necesita conexión.' : err.message, 'error');
    }
    e.target.disabled = false;
    e.target.textContent = 'Guardar';
  };
}

// ── Catálogos: editor en cascada ─────────────────────────────────────────────
// Se elige un nivel y se despliega el siguiente; cada selector trae su lápiz (editar), "+" (agregar) y papelera (eliminar):
// Categoría principal → Subcategoría 1 → Subcategoría 2 → Descripción. Aparte, Color y Proveedor.

async function pantallaCatalogos() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('CATALOGOS_EDITAR')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para editar los catálogos.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('tags') + ' Catálogos', 'Categorías, descripciones, colores y proveedores con los que se registran los artículos')}
    <div class="segmentado">
      <button id="ct-seg-articulos" class="activo">Artículos</button>
      <button id="ct-seg-secciones">Secciones</button>
    </div>
    <div id="ct-contenido"><div class="vacio">Cargando...</div></div>`;

  let pestana = 'articulos';
  const segs = { articulos: document.getElementById('ct-seg-articulos'), secciones: document.getElementById('ct-seg-secciones') };
  const activar = (p) => {
    pestana = p;
    Object.entries(segs).forEach(([k, el]) => el.classList.toggle('activo', k === p));
    dibujar();
  };
  segs.articulos.onclick = () => activar('articulos');
  segs.secciones.onclick = () => activar('secciones');

  function dibujar() {
    const cont = document.getElementById('ct-contenido');
    cont.innerHTML = '<div class="vacio">Cargando...</div>';
    return pestana === 'articulos' ? dibujarCascada(cont) : dibujarSecciones(cont);
  }

  async function dibujarCascada(cont) {
    const est = { cats: [], principal: null, sub1: null, sub2: null, descs: [], desc: null,
                  colores: [], color: null, provs: [], prov: null, editor: null };
    const errorDe = (err) => err.network ? 'Sin conexión con el servidor.' : err.message;
    const ORDEN = ['principal', 'sub1', 'sub2', 'desc'];
    const NIVEL = { principal: 1, sub1: 2, sub2: 3 };
    const hojaId = () => est.sub2 || est.sub1;
    const porNombre = (a, b) => a.nombre.localeCompare(b.nombre, 'es');
    const hijos = (idPadre) => hijosDeCategoria(est.cats, idPadre).slice().sort(idPadre == null ? (a, b) => a.idcat - b.idcat : porNombre);
    const cat = (id) => est.cats.find(c => c.idcat === id) || null;
    const cargarCats = async () => { est.cats = await cargarCategorias(); };
    const cargarDescs = async () => { est.descs = hojaId() ? await cargarDescripciones(hojaId()) : []; };
    const cargarColores = async () => { est.colores = await api('GET', '/api/catalogos/colores'); };
    const cargarProvs = async () => { est.provs = await api('GET', '/api/catalogos/proveedores'); };
    const reiniciarDesde = (clave) => { const i = ORDEN.indexOf(clave); if (i >= 0) ORDEN.slice(i + 1).forEach(k => { est[k] = null; }); };

    try {
      await Promise.all([cargarCats(), cargarColores(), cargarProvs()]);
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(errorDe(err))}</div>`;
      return;
    }

    // ── Filas ──
    const filasArbol = () => [
      { clave: 'principal', num: 1, etiqueta: 'Categoría principal', ayuda: 'Define el comportamiento: equipos con IMEI, accesorios o servicios.',
        items: hijos(null).map(c => [c.idcat, c.nombre]), valor: est.principal, bloqueado: false, vacio: 'Elige la categoría principal...' },
      { clave: 'sub1', num: 2, etiqueta: 'Subcategoría 1', ayuda: 'El tipo de artículo (Celular, Cargador...). Su código corto inicia el código del artículo.',
        items: est.principal ? hijos(est.principal).map(c => [c.idcat, c.nombre + (c.codigo ? '  ·  ' + c.codigo : '')]) : [], valor: est.sub1, bloqueado: !est.principal, vacio: 'Elige la subcategoría 1...' },
      { clave: 'sub2', num: 3, etiqueta: 'Subcategoría 2', ayuda: 'Opcional: marca, tipo de carga, material...',
        items: est.sub1 ? hijos(est.sub1).map(c => [c.idcat, c.nombre]) : [], valor: est.sub2, bloqueado: !est.sub1, vacio: '(ninguna)' },
      { clave: 'desc', num: 4, etiqueta: 'Descripción', ayuda: hojaId() ? `Las descripciones de «${cat(hojaId()).nombre}». Se eligen al registrar y se reutilizan con cualquier color.` : 'Elige antes la subcategoría 1.',
        items: est.descs.map(d => [d.id, d.nombre]), valor: est.desc, bloqueado: !hojaId(), vacio: '(elige una descripción)' },
    ];
    const filasExtra = () => [
      { clave: 'color', icono: 'tags', etiqueta: 'Color', ayuda: 'Se elige al registrar el artículo; va al final de su nombre.',
        items: est.colores.slice().sort(porNombre).map(c => [c.id, c.nombre]), valor: est.color, bloqueado: false, vacio: '(elige un color)' },
      { clave: 'prov', icono: 'truck', etiqueta: 'Proveedor', ayuda: 'Quién surte el artículo (obligatorio al registrar).',
        items: est.provs.slice().sort((a, b) => (a.nombreCorto || '').localeCompare(b.nombreCorto || '', 'es')).map(p => [p.id, p.nombreCorto]), valor: est.prov, bloqueado: false, vacio: '(elige un proveedor)' },
    ];

    const htmlFila = (f) => `
      <div class="cat-nivel ${f.bloqueado ? 'bloqueado' : ''}">
        ${f.num ? `<div class="cat-num">${f.num}</div>` : `<div class="cat-icono">${ic(f.icono)}</div>`}
        <div class="cat-cuerpo">
          <label>${f.etiqueta}</label>
          <div class="cat-ctrl">
            <select data-clave="${f.clave}" ${f.bloqueado ? 'disabled' : ''}>
              <option value="">${escapar(f.vacio)}</option>
              ${f.items.map(([id, txt]) => `<option value="${id}" ${f.valor === id ? 'selected' : ''}>${escapar(txt)}</option>`).join('')}
            </select>
            <div class="cat-acciones">
              <button class="cat-btn" data-act="editar" data-clave="${f.clave}" title="Editar" ${f.valor == null ? 'disabled' : ''}>${ic('pencil')}</button>
              <button class="cat-btn azul" data-act="agregar" data-clave="${f.clave}" title="Agregar" ${f.bloqueado ? 'disabled' : ''}>${ic('plus')}</button>
              <button class="cat-btn rojo" data-act="eliminar" data-clave="${f.clave}" title="Eliminar" ${f.valor == null ? 'disabled' : ''}>${ic('trash-2')}</button>
            </div>
          </div>
          <div class="cat-aviso">${escapar(f.ayuda)}</div>
          <div id="ed-${f.clave}"></div>
        </div>
      </div>`;

    const migas = () => {
      const partes = [];
      const poner = (txt, cls) => partes.push(`<span class="cat-miga ${cls}"><i></i>${escapar(txt)}</span>`);
      if (est.principal) poner(cat(est.principal).nombre, 'n1');
      if (est.sub1) poner(cat(est.sub1).nombre, 'n2');
      if (est.sub2) poner(cat(est.sub2).nombre, 'n3');
      const d = est.descs.find(x => x.id === est.desc); if (d) poner(d.nombre, 'n4');
      const c = est.colores.find(x => x.id === est.color); if (c) poner(c.nombre, 'nc');
      if (partes.length === 0) return '<span class="cat-migas-vacio">Elige un nivel para empezar: se irán desplegando los siguientes.</span>';
      return partes.join(`<span class="cat-sep">${ic('chevron-right')}</span>`);
    };

    // ── Editor en línea (nuevo / editar) ──
    const htmlEditor = (clave) => {
      const ed = est.editor;
      const nuevo = ed.modo === 'nuevo';
      const titulo = (txt) => `<h3>${nuevo ? 'Nuevo' : 'Editar'} · ${txt}</h3>`;
      let campos = '';
      if (NIVEL[clave]) {
        const nivel = NIVEL[clave];
        const actual = nuevo ? null : cat(est[clave]);
        campos = titulo(['categoría principal', 'subcategoría 1', 'subcategoría 2'][nivel - 1]) + `
          <label class="obligatorio">Nombre</label>
          <input id="ed-nombre" maxlength="50" value="${escapar(actual?.nombre || '')}" placeholder="${nivel === 1 ? 'Ej. Accesorios' : nivel === 2 ? 'Ej. Cargador, Celular, Reparación' : 'Ej. Samsung, Pared'}">
          ${nivel === 1 && nuevo ? `<label class="obligatorio">Comportamiento</label>
            <select id="ed-tipo">${TIPOS_PRINCIPAL.map(t => `<option value="${t.valor}">${t.texto}</option>`).join('')}</select>` : ''}
          ${nivel === 2 ? `<label ${nuevo ? 'class="obligatorio"' : ''}>Código corto</label>
            <input id="ed-codigo" maxlength="10" value="${escapar(actual?.codigo || '')}" placeholder="Ej. CAR → CAR-000001">` : ''}
          ${nivel >= 2 ? `<label class="casilla"><input type="checkbox" id="ed-incluir" ${actual ? (actual.incluirEnNombre !== false ? 'checked' : '') : 'checked'}> Su nombre forma parte del nombre del producto</label>` : ''}
          ${!nuevo ? '<div class="ayuda">Al cambiar el nombre se actualizan los nombres de los artículos que cuelgan de aquí.</div>' : ''}`;
      } else if (clave === 'desc') {
        const actual = nuevo ? null : est.descs.find(d => d.id === est.desc);
        campos = titulo(`descripción en «${escapar(cat(hojaId()).nombre)}»`) + `
          <label class="obligatorio">Descripción</label>
          <input id="ed-nombre" maxlength="120" value="${escapar(actual?.nombre || '')}" placeholder="Ej. Iphone Tipo C 20W (sin el color)">
          ${!nuevo ? '<div class="ayuda">Los artículos que la usan se renombran con el nuevo texto.</div>' : ''}`;
      } else if (clave === 'color') {
        const actual = nuevo ? null : est.colores.find(c => c.id === est.color);
        campos = titulo('color') + `
          <label class="obligatorio">Nombre</label>
          <input id="ed-nombre" maxlength="30" value="${escapar(actual?.nombre || '')}" placeholder="Ej. Verde menta">
          ${!nuevo ? '<div class="ayuda">Los artículos de este color se renombran con el nuevo nombre.</div>' : ''}`;
      } else if (clave === 'prov') {
        const p = nuevo ? null : est.provs.find(x => x.id === est.prov);
        campos = titulo('proveedor') + `
          <label class="obligatorio">Nombre corto</label>
          <input id="ed-nombre" maxlength="50" value="${escapar(p?.nombreCorto || '')}" placeholder="Ej. Mayorista Movil MX">
          <label>Razón social</label><input id="ed-fiscal" maxlength="150" value="${escapar(p?.nombreFiscal && p.nombreFiscal !== p.nombreCorto ? p.nombreFiscal : '')}" placeholder="Opcional">
          <div class="fila">
            <div><label>RFC</label><input id="ed-rfc" maxlength="20" value="${escapar(p?.rfcTaxid || '')}" placeholder="Opcional"></div>
            <div><label>Teléfono</label><input id="ed-tel" maxlength="20" inputmode="tel" value="${escapar(p?.telefono || '')}" placeholder="Opcional"></div>
          </div>
          <label>Días de crédito</label><input id="ed-credito" type="number" inputmode="numeric" min="0" value="${p?.diasCredito ?? ''}" placeholder="Opcional">`;
      }
      return `<div class="cat-editor">${campos}
        <div class="grupo-botones">
          <button id="ed-guardar" class="btn btn-azul btn-chico">${ic('check')} Guardar</button>
          <button id="ed-cancelar" class="btn btn-gris btn-chico">Cancelar</button>
        </div></div>`;
    };

    async function guardar() {
      const { clave, modo } = est.editor;
      const nuevo = modo === 'nuevo';
      const val = (id) => (document.getElementById(id)?.value || '').trim();
      const btn = document.getElementById('ed-guardar');
      const nombre = val('ed-nombre');
      if (!nombre) { mostrarMensaje(root, 'Escribe el nombre.', 'error'); return; }
      btn.disabled = true;
      try {
        let aviso = 'Guardado.';
        if (NIVEL[clave]) {
          const nivel = NIVEL[clave];
          const cuerpo = { nombreCat: nombre };
          if (nivel === 1) cuerpo.tipo = nuevo ? val('ed-tipo') : cat(est.principal).tipo;
          if (nivel === 2) {
            cuerpo.codigo = val('ed-codigo');
            if (nuevo && !cuerpo.codigo) { mostrarMensaje(root, 'Indica el código corto.', 'error'); btn.disabled = false; return; }
          }
          if (nivel >= 2) cuerpo.incluirEnNombre = document.getElementById('ed-incluir').checked;
          if (nuevo) {
            cuerpo.idCategoriaSuperior = nivel === 1 ? null : (nivel === 2 ? est.principal : est.sub1);
            const n = await api('POST', '/api/categorias', cuerpo);
            await cargarCats();
            reiniciarDesde(clave);
            est[clave] = n.idcat;
            aviso = `«${n.nombre}» creada.`;
          } else {
            const c = cat(est[clave]);
            cuerpo.idCategoriaSuperior = c.idCategoriaSuperior ?? null;
            await api('PUT', '/api/categorias/' + c.idcat, cuerpo);
            await cargarCats();
            aviso = 'Categoría actualizada.';
          }
          await cargarDescs();
          if (!est.descs.some(d => d.id === est.desc)) est.desc = null;
        } else if (clave === 'desc') {
          if (nuevo) {
            const d = await api('POST', '/api/descripciones', { idCategoria: hojaId(), nombre });
            await cargarDescs();
            est.desc = d.id;
            aviso = `«${d.nombre}» lista para elegir.`;
          } else {
            await api('PUT', '/api/descripciones/' + est.desc, { nombre });
            await cargarDescs();
            aviso = 'Descripción actualizada.';
          }
        } else if (clave === 'color') {
          if (nuevo) {
            const c = await api('POST', '/api/catalogos/colores', { nombre });
            await cargarColores();
            est.color = c?.id ?? est.colores.find(x => x.nombre.toLowerCase() === nombre.toLowerCase())?.id ?? null;
            aviso = `Color «${nombre}» creado.`;
          } else {
            await api('PUT', '/api/catalogos/colores/' + est.color, { nombre });
            await cargarColores();
            aviso = 'Color actualizado.';
          }
        } else if (clave === 'prov') {
          const previo = nuevo ? null : est.provs.find(x => x.id === est.prov);
          const cuerpo = {
            nombreCorto: nombre,
            nombreFiscal: val('ed-fiscal') || null,
            rfcTaxid: val('ed-rfc') || null,
            telefono: val('ed-tel') || null,
            diasCredito: val('ed-credito') === '' ? null : Number(val('ed-credito')),
            emailContacto: previo?.emailContacto ?? null,
            nombreContacto: previo?.nombreContacto ?? null,
            categoria: previo?.categoria ?? null,
            condicionesGarantia: previo?.condicionesGarantia ?? null,
          };
          if (nuevo) {
            const p = await api('POST', '/api/catalogos/proveedores', cuerpo);
            await cargarProvs();
            est.prov = p?.id ?? est.provs.find(x => (x.nombreCorto || '').toLowerCase() === nombre.toLowerCase())?.id ?? null;
            aviso = `Proveedor «${nombre}» creado.`;
          } else {
            await api('PUT', '/api/catalogos/proveedores/' + est.prov, cuerpo);
            await cargarProvs();
            aviso = 'Proveedor actualizado.';
          }
        }
        est.editor = null;
        mostrarMensaje(root, aviso, 'ok');
        render();
      } catch (err) {
        mostrarMensaje(root, errorDe(err), 'error');
        btn.disabled = false;
      }
    }

    async function eliminar(clave) {
      const rotulo = {
        principal: () => cat(est.principal)?.nombre, sub1: () => cat(est.sub1)?.nombre, sub2: () => cat(est.sub2)?.nombre,
        desc: () => est.descs.find(d => d.id === est.desc)?.nombre, color: () => est.colores.find(c => c.id === est.color)?.nombre,
        prov: () => est.provs.find(p => p.id === est.prov)?.nombreCorto,
      }[clave]();
      if (!confirm(`¿Eliminar "${rotulo}"? Solo se puede si ningún artículo activo lo usa. Desaparece de las listas pero conserva su historial.`)) return;
      try {
        if (NIVEL[clave]) {
          await api('DELETE', '/api/categorias/' + est[clave]);
          await cargarCats();
          reiniciarDesde(clave);
          est[clave] = null;
          await cargarDescs();
        } else if (clave === 'desc') {
          await api('DELETE', '/api/descripciones/' + est.desc);
          est.desc = null;
          await cargarDescs();
        } else if (clave === 'color') {
          await api('DELETE', '/api/catalogos/colores/' + est.color);
          est.color = null;
          await cargarColores();
        } else if (clave === 'prov') {
          await api('DELETE', '/api/catalogos/proveedores/' + est.prov);
          est.prov = null;
          await cargarProvs();
        }
        est.editor = null;
        mostrarMensaje(root, `«${rotulo}» eliminado.`, 'ok');
        render();
      } catch (err) { mostrarMensaje(root, errorDe(err), 'error'); }
    }

    function render() {
      cont.innerHTML = `
        <div class="cat-migas">${migas()}</div>
        <div class="cat-titulo-seccion">Categorías y descripción</div>
        <div class="cat-bloque cat-pasos">${filasArbol().map(htmlFila).join('')}</div>
        <div class="cat-titulo-seccion">Color y proveedor</div>
        <div class="cat-bloque">${filasExtra().map(htmlFila).join('')}</div>`;

      cont.querySelectorAll('select[data-clave]').forEach(sel => sel.onchange = async () => {
        const clave = sel.dataset.clave;
        est[clave] = sel.value ? Number(sel.value) : null;
        reiniciarDesde(clave);
        est.editor = null;
        if (NIVEL[clave]) await cargarDescs();
        render();
      });
      cont.querySelectorAll('.cat-btn').forEach(b => b.onclick = () => {
        const clave = b.dataset.clave;
        if (b.dataset.act === 'eliminar') { eliminar(clave); return; }
        est.editor = { clave, modo: b.dataset.act === 'agregar' ? 'nuevo' : 'editar' };
        render();
      });
      if (est.editor) {
        const lugar = document.getElementById('ed-' + est.editor.clave);
        lugar.innerHTML = htmlEditor(est.editor.clave);
        document.getElementById('ed-guardar').onclick = guardar;
        document.getElementById('ed-cancelar').onclick = () => { est.editor = null; render(); };
        const campo = document.getElementById('ed-nombre');
        campo.addEventListener('keydown', (e) => { if (e.key === 'Enter') guardar(); });
        campo.focus();
      }
    }
    render();
  }

  // ── Secciones (sin cambios) ──
  async function dibujarSecciones(cont) {
    try {
      const [secciones, tiendas] = await Promise.all([
        api('GET', '/api/catalogos/secciones'),
        api('GET', '/api/tiendas'),
      ]);
      let codti = tiendas.find(t => t.codti === s.codti)?.codti ?? tiendas[0]?.codti;
      const render = () => {
        const deLaTienda = secciones.filter(sec => sec.codti === codti);
        cont.innerHTML = `
          <div class="tarjeta">
            <h2 style="margin-top:0;">Nueva sección</h2>
            <label class="obligatorio">Sucursal</label>
            <select id="ct-seccion-tienda">${tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join('')}</select>
            <label class="obligatorio">Nombre</label>
            <div class="fila">
              <input id="ct-seccion-nombre" placeholder="Ej. Vitrina 2, Bodega">
              <button id="ct-seccion-guardar" class="btn btn-verde btn-chico" style="flex:0 0 auto;">Guardar</button>
            </div>
          </div>
          <h2>Secciones de ${escapar(tiendas.find(t => t.codti === codti)?.nombre || '')}</h2>
          ${deLaTienda.length === 0 ? '<div class="vacio">Sin secciones.</div>'
            : deLaTienda.map(sec => `
              <div class="detalle-fila" data-sec="${sec.id}">
                <span class="k">${escapar(sec.nombre)}</span>
                <span class="v">
                  <button class="btn btn-gris btn-chico sc-renombrar" data-id="${sec.id}" data-nombre="${escapar(sec.nombre)}">${ic('pencil')} Renombrar</button>
                  ${deLaTienda.length > 1 ? `<button class="btn btn-gris btn-chico sc-mover" data-id="${sec.id}">${ic('arrow-left-right')} Pasar todo a otra</button>` : ''}
                </span>
              </div>
              <div class="sc-panel oculto" id="sc-panel-${sec.id}"></div>`).join('')}`;
        // Renombrar una sección: se actualiza en todo lo que la usa
        cont.querySelectorAll('.sc-renombrar').forEach(b => b.onclick = () => {
          const panel = document.getElementById('sc-panel-' + b.dataset.id);
          panel.classList.remove('oculto');
          panel.innerHTML = `<div class="tarjeta" style="background:var(--gris-claro);">
            <label class="obligatorio">Nuevo nombre</label>
            <div class="fila"><input id="sc-nombre-${b.dataset.id}" value="${b.dataset.nombre}" maxlength="50">
              <button class="btn btn-verde btn-chico sc-ok" style="flex:0 0 auto;">Guardar</button>
              <button class="btn btn-gris btn-chico sc-no" style="flex:0 0 auto;">Cancelar</button></div></div>`;
          panel.querySelector('.sc-no').onclick = () => { panel.classList.add('oculto'); panel.innerHTML = ''; };
          panel.querySelector('.sc-ok').onclick = async (e) => {
            const nombre = document.getElementById('sc-nombre-' + b.dataset.id).value.trim();
            if (!nombre) { mostrarMensaje(root, 'Escribe el nombre.', 'error'); return; }
            e.target.disabled = true;
            try {
              await api('PUT', `/api/catalogos/secciones/${b.dataset.id}?nombre=${encodeURIComponent(nombre)}`);
              mostrarMensaje(root, 'Sección renombrada.', 'ok');
              dibujarSecciones(cont);
            } catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); e.target.disabled = false; }
          };
        });
        // Pasar todo lo que tiene una sección a otra (y dejar la primera vacía)
        cont.querySelectorAll('.sc-mover').forEach(b => b.onclick = () => {
          const panel = document.getElementById('sc-panel-' + b.dataset.id);
          const otras = deLaTienda.filter(x => String(x.id) !== b.dataset.id);
          panel.classList.remove('oculto');
          panel.innerHTML = `<div class="tarjeta" style="background:var(--gris-claro);">
            <label class="obligatorio">Pasar todo lo que hay en «${escapar(deLaTienda.find(x => String(x.id) === b.dataset.id)?.nombre || '')}» a</label>
            <select id="sc-destino-${b.dataset.id}">${otras.map(x => `<option value="${x.id}">${escapar(x.nombre)}</option>`).join('')}</select>
            <div class="grupo-botones"><button class="btn btn-azul btn-chico sc-ok">Pasar todo</button><button class="btn btn-gris btn-chico sc-no">Cancelar</button></div></div>`;
          panel.querySelector('.sc-no').onclick = () => { panel.classList.add('oculto'); panel.innerHTML = ''; };
          panel.querySelector('.sc-ok').onclick = async (e) => {
            const destino = document.getElementById('sc-destino-' + b.dataset.id).value;
            if (!confirm('¿Pasar todo a la otra sección? Los equipos y productos cambian de sección.')) return;
            e.target.disabled = true;
            try {
              await api('POST', `/api/catalogos/secciones/${b.dataset.id}/mover?destino=${destino}`);
              mostrarMensaje(root, 'Listo: todo pasó a la otra sección.', 'ok');
              dibujarSecciones(cont);
            } catch (err) { mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error'); e.target.disabled = false; }
          };
        });
        document.getElementById('ct-seccion-tienda').value = codti;
        document.getElementById('ct-seccion-tienda').onchange = (e) => { codti = Number(e.target.value); render(); };
        document.getElementById('ct-seccion-guardar').onclick = async (e) => {
          const nombre = document.getElementById('ct-seccion-nombre').value.trim();
          if (!nombre) { mostrarMensaje(root, 'Indica el nombre de la sección.', 'error'); return; }
          e.target.disabled = true;
          try {
            await api('POST', '/api/catalogos/secciones', { codti, nombre });
            mostrarMensaje(root, `Sección "${nombre}" creada.`, 'ok');
            dibujarSecciones(cont);
          } catch (err) {
            mostrarMensaje(root, err.network ? 'Sin conexión con el servidor.' : err.message, 'error');
            e.target.disabled = false;
          }
        };
      };
      render();
    } catch (err) {
      cont.innerHTML = `<div class="mensaje error">${escapar(err.network ? 'Sin conexión con el servidor.' : err.message)}</div>`;
    }
  }

  dibujar();
}

// ── Arranque ──────────────────────────────────────────────────────────────

Net.iniciar();
aplicarLogoEnPantalla();            // con lo último que se supo (sirve sin conexión)
cargarLogo().then(aplicarLogoEnPantalla);
render();
actualizarBadgeNotificaciones();

if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/app/sw.js').catch(() => { /* sin HTTPS/localhost no se puede registrar; la app sigue funcionando en línea */ });
  });
}
