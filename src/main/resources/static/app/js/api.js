/**
 * Sesión (token JWT) y llamadas a la API. La página se sirve desde el mismo servidor (mismo origen), así que
 * las rutas son relativas.
 */
const Sesion = (() => {
  const CLAVE = 'skycel_web_session';

  function obtener() {
    try { return JSON.parse(localStorage.getItem(CLAVE)); } catch { return null; }
  }
  function guardar(s) { localStorage.setItem(CLAVE, JSON.stringify(s)); }
  function limpiar() { localStorage.removeItem(CLAVE); }
  function activa() { return !!obtener()?.token; }
  /** Cambia la sucursal en la que está trabajando ahora (un vendedor no tiene tienda fija: rota día a día). */
  function cambiarTienda(codti, nombreTienda) {
    const s = obtener();
    if (!s) return;
    s.codti = codti;
    s.nombreTienda = nombreTienda;
    delete s.sucursalPendiente;   // ya eligió dónde trabaja
    guardar(s);
  }

  /** ¿Puede esta persona hacer la acción? root siempre; los demás según los permisos que root dio a su rol (se piden al entrar). */
  function tiene(...codigos) {
    const s = obtener();
    if (!s) return false;
    if (s.rol === 'ROOT') return true;
    return codigos.some(c => (s.permisos || []).includes(c));
  }
  /** Los permisos de su rol cambian en el servidor sin que ella vuelva a entrar: se traen una vez por carga de la página. */
  let permisosPedidos = false;
  async function cargarPermisos(forzar) {
    const s = obtener();
    if (!s || (permisosPedidos && !forzar)) return false;
    try {
      const r = await api('GET', '/api/permisos/mios');
      permisosPedidos = true;
      const actual = obtener();
      if (!actual) return false;
      let cambio = JSON.stringify(actual.permisos || null) !== JSON.stringify(r.permisos || []);
      actual.permisos = r.permisos || [];
      // Si un administrador le cambió la sucursal o el rol, la sesión abierta se pone al día (un vendedor y un administrador
      // eligen su sucursal de trabajo ellos mismos, así que a ellos no se les mueve)
      if (r.rol && r.codti != null && r.rol !== 'VENDEDOR' && r.rol !== 'ROOT' && r.rol !== 'ADMIN'
          && (actual.codti !== r.codti || actual.rol !== r.rol || !!actual.tecnicoEncargado !== !!r.tecnicoEncargado)) {
        actual.codti = r.codti;
        actual.nombreTienda = r.nombreTienda;
        actual.rol = r.rol;
        actual.tecnicoEncargado = !!r.tecnicoEncargado;
        cambio = true;
      }
      guardar(actual);
      return cambio;
    } catch { return false; }
  }

  return { obtener, guardar, limpiar, activa, cambiarTienda, tiene, cargarPermisos };
})();

/** true si el modelo de datos habla de "éxito" (StandardApiResponse envuelto); si no, se usa el JSON tal cual. */
function desenvolver(json) {
  if (json && typeof json === 'object' && typeof json.success === 'boolean') return json.data;
  return json;
}

class ApiError extends Error {
  constructor(message, opts = {}) {
    super(message);
    this.network = !!opts.network;
    this.auth = !!opts.auth;
    this.status = opts.status;
  }
}

/** {@code espera}: milisegundos antes de darlo por perdido; las operaciones sobre muchos renglones piden más. */
async function api(method, ruta, cuerpo, espera = 10000) {
  const s = Sesion.obtener();
  const headers = { 'Content-Type': 'application/json' };
  if (s && s.token) headers['Authorization'] = 'Bearer ' + s.token;

  let res;
  try {
    const controlador = typeof AbortSignal !== 'undefined' && AbortSignal.timeout ? AbortSignal.timeout(espera) : undefined;
    res = await fetch(ruta, {
      method,
      headers,
      body: cuerpo !== undefined ? JSON.stringify(cuerpo) : undefined,
      signal: controlador,
    });
  } catch (err) {
    throw new ApiError('Sin conexión con el servidor', { network: true });
  }

  if (res.status === 401) {
    Sesion.limpiar();
    throw new ApiError('La sesión expiró: inicia sesión de nuevo', { auth: true, status: 401 });
  }

  let json = null;
  try { json = await res.json(); } catch { /* respuesta vacía, p. ej. 204 */ }

  if (!res.ok) {
    // El manejador de errores del backend responde { type, title, status, description, ... } (estilo RFC7807);
    // algunos otros casos usan message/mensaje/error. Se prueban en ese orden.
    const msg = (json && (json.description || json.title || json.message || json.mensaje || json.error))
      || ('Error del servidor (' + res.status + ')');
    throw new ApiError(msg, { status: res.status });
  }
  return desenvolver(json);
}

/** Una imagen protegida (necesita el token): se baja como archivo y se devuelve una dirección local para un <img>. */
async function apiImagenUrl(ruta) {
  const s = Sesion.obtener();
  const res = await fetch(ruta, { headers: s && s.token ? { 'Authorization': 'Bearer ' + s.token } : {} });
  if (!res.ok) throw new ApiError('No se pudo cargar la imagen (' + res.status + ')', { status: res.status });
  return URL.createObjectURL(await res.blob());
}

/** Sube una imagen tal cual (cuerpo JPEG/PNG) y devuelve la respuesta de la API. */
async function apiSubirImagen(ruta, blob) {
  const s = Sesion.obtener();
  const headers = { 'Content-Type': blob.type || 'image/jpeg' };
  if (s && s.token) headers['Authorization'] = 'Bearer ' + s.token;
  let res;
  try { res = await fetch(ruta, { method: 'POST', headers, body: blob }); }
  catch { throw new ApiError('Sin conexión con el servidor', { network: true }); }
  if (res.status === 401) { Sesion.limpiar(); throw new ApiError('La sesión expiró: inicia sesión de nuevo', { auth: true, status: 401 }); }
  let json = null;
  try { json = await res.json(); } catch { /* sin cuerpo */ }
  if (!res.ok) throw new ApiError((json && (json.description || json.title || json.message)) || ('Error del servidor (' + res.status + ')'), { status: res.status });
  return desenvolver(json);
}

/** Reduce una foto del celular (varios MB) a un JPEG de hasta 1280 px por lado, que pesa unos 150 KB. */
async function reducirFoto(archivo, lado = 1280, calidad = 0.72) {
  const bmp = await createImageBitmap(archivo);
  const f = Math.min(1, lado / Math.max(bmp.width, bmp.height));
  const c = document.createElement('canvas');
  c.width = Math.round(bmp.width * f);
  c.height = Math.round(bmp.height * f);
  c.getContext('2d').drawImage(bmp, 0, 0, c.width, c.height);
  return await new Promise((ok, mal) => c.toBlob(b => b ? ok(b) : mal(new Error('No se pudo preparar la foto')), 'image/jpeg', calidad));
}
