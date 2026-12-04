/* Ajuste de existencias (solo administradores): se elige la sucursal, se arma una lista escaneando (cada lectura suma una pieza)
   o buscando y poniendo la cantidad, y al final se descuenta, se incrementa o se marca como rezagada toda junta. Nada cambia
   antes de aplicar. Es el mismo módulo de JSystem (usa /api/inventario/ajustes). Usa las funciones comunes de app.js. */

const puedeAjustarExistencias = () => {
  const s = Sesion.obtener();
  return !!s && SUPERIOR.includes(s.rol) && Sesion.tiene('INVENTARIO_AJUSTAR');
};

const AJUSTES = {
  DESCONTAR: { texto: 'Descontar de existencias', boton: 'Descontar', mueve: true,
    motivos: ['Dañada', 'Obsoleta', 'Robo o extravío', 'Muestra, regalo o consumo', 'Error de captura', 'Faltante en conteo', 'Otro'] },
  INCREMENTAR: { texto: 'Incrementar existencias', boton: 'Incrementar', mueve: true,
    motivos: ['Sobrante en conteo', 'Error de captura', 'Ajuste de inventario', 'Otro'] },
  MARCAR_REZAGADO: { texto: 'Marcar como rezagada', boton: 'Marcar rezagadas', mueve: false, motivos: [] },
  QUITAR_REZAGADO: { texto: 'Quitar la marca de rezagada', boton: 'Quitar marca', mueve: false, motivos: [] },
};
/** Más que esto es un código escaneado en el campo equivocado, no una cantidad. */
const AJUSTE_CANTIDAD_MAXIMA = 100000;
/** La lista en curso se guarda mientras la pestaña siga abierta: salir de la pantalla o recargar no la borra. */
const AJUSTE_CLAVE = 'skycel_ajuste_lista';
/** Mientras se está aplicando no se puede volver a mandar, aunque se salga de la pantalla y se regrese. */
let ajusteAplicando = false;
let ajusteEnCurso = null;

const ajusteNum = (d) => {
  const n = Number(d || 0);
  return Math.abs(n - Math.round(n)) < 0.005 ? String(Math.round(n)) : n.toFixed(2);
};
const ajusteClaveDe = (a) => a.equipo ? a.imei : a.codigo;

function ajusteEstado() {
  const usuario = Sesion.obtener()?.idusuario ?? Sesion.obtener()?.username;
  if (ajusteEnCurso && ajusteEnCurso.usuario === usuario) return ajusteEnCurso;
  let guardado = null;
  try { guardado = JSON.parse(sessionStorage.getItem(AJUSTE_CLAVE)); } catch { /* sin almacenamiento: se empieza de cero */ }
  ajusteEnCurso = guardado && guardado.usuario === usuario ? guardado
    : { usuario, codti: null, accion: 'DESCONTAR', motivo: '', notas: '', folio: uuid(), lista: [] };
  return ajusteEnCurso;
}
function ajusteGuardar() {
  try { sessionStorage.setItem(AJUSTE_CLAVE, JSON.stringify(ajusteEnCurso)); } catch { /* sigue en memoria */ }
}
/** Lista nueva en la misma sucursal y con la misma acción. El folio nuevo es lo que permite volver a aplicar. */
function ajusteVaciar() {
  Object.assign(ajusteEnCurso, { lista: [], folio: uuid(), motivo: '', notas: '' });
  ajusteGuardar();
}

/** Un tono grave: quien escanea no siempre mira la pantalla. */
function ajustePitido() {
  try {
    desbloquearAudio();
    if (!ctxAudio || ctxAudio.state !== 'running') return;
    const osc = ctxAudio.createOscillator(), vol = ctxAudio.createGain();
    osc.type = 'square';
    osc.frequency.value = 220;
    vol.gain.value = 0.18;
    osc.connect(vol).connect(ctxAudio.destination);
    osc.start();
    osc.stop(ctxAudio.currentTime + 0.25);
  } catch { /* sin audio */ }
}

async function pantallaAjusteExistencias() {
  if (!puedeAjustarExistencias()) { root.innerHTML = '<div class="tarjeta">Solo un administrador puede ajustar existencias.</div>'; return; }
  const estado = ajusteEstado();
  const verCostos = Sesion.tiene('COSTOS_VER');
  root.innerHTML = `
    ${cabeceraPantalla(ic('clipboard-list') + ' Ajuste de existencias', 'Descuenta mercancía dañada u obsoleta, incrementa o marca rezagada, en la sucursal que elijas')}
    <div class="tarjeta iv-filtros">
      <div class="aj-arriba">
        <div><label>Sucursal</label><select id="aj-tienda"><option value="">Elige la sucursal</option></select></div>
        <div><label>Qué hacer</label><select id="aj-accion">${Object.entries(AJUSTES).map(([v, a]) => `<option value="${v}">${a.texto}</option>`).join('')}</select></div>
        <div id="aj-c-motivo"><label>Motivo</label><select id="aj-motivo"></select></div>
        <div id="aj-c-notas"><label>Notas</label><input id="aj-notas" placeholder="Opcional (obligatorias con «Otro»)" maxlength="200" autocomplete="off"></div>
      </div>
    </div>
    <div class="aj-capturas">
      <div class="tarjeta iv-filtros">
        <h2>Escaneando</h2>
        <form id="aj-f-escaner" class="fila" autocomplete="off">
          <input id="aj-escaner" placeholder="Escanea el código o IMEI: cada lectura suma 1" autocapitalize="characters" enterkeyhint="done">
          <button class="btn btn-azul btn-chico aj-boton">${ic('plus')}</button>
        </form>
        <div id="aj-lectura" class="aj-lectura" aria-live="polite"></div>
      </div>
      <div class="tarjeta iv-filtros">
        <h2>Por cantidad</h2>
        <form id="aj-f-cantidad" class="fila" autocomplete="off">
          <input id="aj-articulo" placeholder="Código o nombre del artículo">
          <input id="aj-cantidad" class="aj-cantidad" inputmode="decimal" placeholder="Cantidad">
          <button class="btn btn-gris btn-chico aj-boton">Agregar</button>
        </form>
        <div class="ayuda">Si escribes un nombre, eliges el artículo de la lista. Los equipos se agregan por IMEI.</div>
      </div>
    </div>
    <div class="tarjeta iv-filtros" id="aj-lista"></div>
    <div class="barra-acciones">
      <span id="aj-totales" class="ba-texto"></span>
      <div class="ba-botones">
        <button type="button" id="aj-rezagadas" class="btn btn-gris btn-chico">${ic('hourglass')} <span class="ba-largo">Ver rezagadas</span><span class="ba-corto">Rezagadas</span></button>
        <button type="button" id="aj-vaciar" class="btn btn-gris btn-chico">${ic('x')} Vaciar<span class="ba-largo"> lista</span></button>
        <button type="button" id="aj-aplicar" class="btn btn-azul btn-chico">Aplicar</button>
      </div>
    </div>`;

  const $ = (id) => document.getElementById(id);
  const cont = $('aj-lista');
  const sigueAqui = () => document.getElementById('aj-lista') === cont;
  const errorDe = (err) => err.network ? 'Sin conexión con el servidor.' : err.message;
  const accion = () => AJUSTES[estado.accion];
  let tiendas = [];
  let pendientes = 0;
  let cola = Promise.resolve();   // una lectura a la vez: así entran en orden y no se pierde ninguna

  const nombreTienda = () => tiendas.find(t => t.codti === estado.codti)?.nombre || 'la sucursal';
  const aviso = (texto, problema) => {
    const div = $('aj-lectura');
    div.textContent = texto;
    div.classList.toggle('mal', !!problema);
    if (problema) ajustePitido();
  };
  const hayTienda = () => {
    if (estado.codti) return true;
    aviso('Primero elige la sucursal.', true);
    $('aj-tienda').focus();
    return false;
  };

  const queda = (r) => {
    if (estado.accion === 'INCREMENTAR') return r.articulo.equipo ? 'No se suma' : ajusteNum((r.articulo.existencia || 0) + r.cantidad);
    return ajusteNum((r.articulo.existencia || 0) - r.cantidad);
  };
  const malQueda = (texto) => texto.startsWith('-') || texto.startsWith('No ');

  const totales = () => {
    const n = estado.lista.length;
    let texto = n ? `${n} artículo${n === 1 ? '' : 's'}` : '';
    if (n && accion().mueve) {
      const piezas = estado.lista.reduce((t, r) => t + r.cantidad, 0);
      texto += ` · ${ajusteNum(piezas)} pieza${piezas === 1 ? '' : 's'}`;
      if (verCostos) texto += ` · ${formatoDinero(estado.lista.reduce((t, r) => t + r.cantidad * (r.articulo.costo || 0), 0))} a costo`;
    }
    return texto;
  };
  const resumir = () => {
    if (!sigueAqui()) return;
    $('aj-totales').textContent = [totales(), pendientes ? 'buscando…' : '', ajusteAplicando ? 'aplicando…' : ''].filter(Boolean).join(' · ');
    $('aj-aplicar').disabled = !estado.lista.length || pendientes > 0 || ajusteAplicando;
    $('aj-vaciar').disabled = !estado.lista.length || ajusteAplicando;
    $('aj-rezagadas').disabled = ajusteAplicando;
  };

  const pintar = (resaltar) => {
    if (!sigueAqui()) return;
    const mueve = accion().mueve;
    if (!estado.lista.length) {
      cont.innerHTML = '<div class="vacio">La lista está vacía. Escanea o agrega artículos; nada cambia hasta que la apliques.</div>';
    } else {
      cont.innerHTML = `<table class="tabla-simple aj-tabla">
        <thead><tr><th>Artículo</th><th>Código / IMEI</th><th class="num">Hay</th>${mueve ? '<th class="num">Cantidad</th><th class="num">Quedará</th>' : ''}<th>Rezagada hoy</th><th></th></tr></thead>
        <tbody>${estado.lista.map((r, i) => {
          const q = queda(r);
          return `<tr data-i="${i}" class="${resaltar === r ? 'marcado' : ''}">
            <td class="aj-nombre">${escapar(r.articulo.nombre)}</td>
            <td data-t="Código">${escapar(ajusteClaveDe(r.articulo))}</td>
            <td class="num" data-t="Hay">${ajusteNum(r.articulo.existencia)}</td>
            ${mueve ? `<td class="num" data-t="Cantidad">${r.articulo.equipo ? '1' : `<input class="aj-n" inputmode="decimal" value="${ajusteNum(r.cantidad)}" aria-label="Cantidad">`}</td>
            <td class="num aj-queda ${malQueda(q) ? 'mal' : ''}" data-t="Quedará">${q}</td>` : ''}
            <td data-t="Rezagada hoy">${r.articulo.rezagado ? 'Sí' : '—'}</td>
            <td class="aj-quitar"><button type="button" class="btn-quitar" title="Quitar de la lista">${ic('x')}</button></td></tr>`;
        }).join('')}</tbody></table>`;
    }
    resumir();
  };

  // ── Sucursal y acción ──
  const ajustarAccion = () => {
    const a = accion();
    $('aj-motivo').innerHTML = '<option value="">Elige el motivo</option>' + a.motivos.map(m => `<option>${m}</option>`).join('');
    $('aj-motivo').value = a.motivos.includes(estado.motivo) ? estado.motivo : '';
    $('aj-c-motivo').classList.toggle('oculto', !a.mueve);
    $('aj-c-notas').classList.toggle('oculto', !a.mueve);
    $('aj-cantidad').classList.toggle('oculto', !a.mueve);
    $('aj-aplicar').textContent = a.boton;
    pintar();
  };
  $('aj-accion').value = estado.accion;
  $('aj-accion').onchange = () => { estado.accion = $('aj-accion').value; estado.motivo = ''; ajusteGuardar(); ajustarAccion(); };
  $('aj-motivo').onchange = () => { estado.motivo = $('aj-motivo').value; ajusteGuardar(); };
  $('aj-notas').value = estado.notas;
  $('aj-notas').addEventListener('input', () => { estado.notas = $('aj-notas').value; ajusteGuardar(); });
  $('aj-tienda').onchange = () => {
    const nueva = Number($('aj-tienda').value) || null;
    if (nueva === estado.codti) return;
    if (!nueva || ajusteAplicando || (estado.lista.length && !confirm(`¿Cambiar de sucursal?\n\nLa lista es de ${nombreTienda()} y se vaciará. No se ha cambiado ninguna existencia.`))) {
      $('aj-tienda').value = estado.codti || '';
      return;
    }
    ajusteVaciar();
    estado.codti = nueva;
    ajusteGuardar();
    $('aj-notas').value = '';
    aviso('');
    ajustarAccion();
    $('aj-escaner').focus();
  };

  // ── Agregar ──
  const buscarRenglon = (clave) => estado.lista.find(r => ajusteClaveDe(r.articulo).toUpperCase() === clave.toUpperCase());
  const mostrarAgregado = (r) => {
    const falta = estado.accion === 'DESCONTAR' && r.cantidad > (r.articulo.existencia || 0);
    aviso(r.articulo.nombre + (accion().mueve ? '  ·  ' + ajusteNum(r.cantidad) : '') + (falta ? '  ·  solo hay ' + ajusteNum(r.articulo.existencia) : ''), falta);
    ajusteGuardar();
    pintar(r);
  };
  const sumar = (r, cantidad) => {
    if (r.articulo.equipo) { aviso(`El equipo ${r.articulo.imei} ya está en la lista.`, true); return false; }
    if (accion().mueve) r.cantidad += cantidad;
    mostrarAgregado(r);
    return true;
  };
  const agregar = (a, cantidad) => {
    if (a.equipo && estado.accion === 'INCREMENTAR') {
      aviso('Los equipos no se suman por cantidad: dalos de alta o reactívalos en Equipos.', true);
      return false;
    }
    const ya = buscarRenglon(ajusteClaveDe(a));
    if (ya) return sumar(ya, cantidad);
    const nuevo = { articulo: a, cantidad: a.equipo ? 1 : cantidad };
    estado.lista.unshift(nuevo);
    mostrarAgregado(nuevo);
    return true;
  };

  /** Pide al servidor lo que corresponde al texto, en fila: la siguiente lectura espera a que termine esta. */
  const pedir = (texto, alLlegar, deEscaner) => {
    const codti = estado.codti;
    const folio = estado.folio;
    pendientes++;
    resumir();
    cola = cola.then(async () => {
      let r = null, falla = null;
      try { r = await api('GET', `/api/inventario/ajustes/buscar?codti=${codti}&texto=${encodeURIComponent(texto)}`); }
      catch (err) { falla = errorDe(err); }
      // si mientras tanto se salió, se cambió de sucursal o se vació la lista, esta lectura ya no cuenta
      if (sigueAqui() && estado.codti === codti && estado.folio === folio) {
        if (falla || !r.articulos.length) aviso((deEscaner ? `No se agregó ${texto}: ` : '') + (falla || 'sin resultados.'), true);
        else await alLlegar(r);
      }
      pendientes--;
      resumir();
    }).catch((err) => { pendientes = 0; aviso(err.message, true); resumir(); });
  };

  const elegirArticulo = (encontrados) => new Promise((resolver) => {
    let elegido = null;
    const v = abrirVentana('Elige el artículo', `
      ${encontrados.length >= 30 ? '<div class="ayuda">Hay muchos; se muestran 30. Escribe más palabras para acotar.</div>' : ''}
      ${encontrados.map((a, i) => `<button type="button" class="aj-opcion" data-i="${i}"><strong>${escapar(a.nombre)}</strong><small>${escapar(a.codigo)} · hay ${ajusteNum(a.existencia)}</small></button>`).join('')}`,
      () => resolver(elegido));
    v.cuerpo.querySelectorAll('.aj-opcion').forEach(b => { b.onclick = () => { elegido = encontrados[Number(b.dataset.i)]; v.cerrar(); }; });
    v.cuerpo.querySelector('.aj-opcion').focus();
  });

  $('aj-f-escaner').onsubmit = (e) => {
    e.preventDefault();
    const codigo = $('aj-escaner').value.trim().toUpperCase();
    if (!codigo || !hayTienda() || ajusteAplicando) return;
    $('aj-escaner').value = '';
    const ya = buscarRenglon(codigo);
    if (ya) { sumar(ya, 1); return; }
    pedir(codigo, (r) => {
      if (!r.exacto) {
        aviso(`«${codigo}» no es un código ni un IMEI de ${nombreTienda()}. Para buscar por nombre usa «Por cantidad».`, true);
        return;
      }
      agregar(r.articulos[0], 1);
    }, true);
  };

  $('aj-articulo').addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && accion().mueve && !$('aj-cantidad').value.trim()) { e.preventDefault(); $('aj-cantidad').focus(); }
  });
  $('aj-f-cantidad').onsubmit = (e) => {
    e.preventDefault();
    const texto = $('aj-articulo').value.trim();
    if (!texto) { $('aj-articulo').focus(); return; }
    if (!hayTienda() || ajusteAplicando) return;
    let cantidad = 1;
    if (accion().mueve) {
      const escrito = $('aj-cantidad').value.trim().replace(/[,\s]/g, '');
      if (!escrito) { aviso('Escribe la cantidad.', true); $('aj-cantidad').focus(); return; }
      cantidad = Number(escrito);
      if (!(cantidad > 0 && cantidad <= AJUSTE_CANTIDAD_MAXIMA)) {
        aviso('La cantidad debe ser un número mayor a 0.', true);
        $('aj-cantidad').value = '';
        $('aj-cantidad').focus();
        return;
      }
    }
    pedir(texto, async (r) => {
      const elegido = r.exacto ? r.articulos[0] : await elegirArticulo(r.articulos);
      if (!elegido || !sigueAqui()) return;
      if (agregar(elegido, cantidad)) {
        $('aj-articulo').value = '';
        $('aj-cantidad').value = '';
        $('aj-articulo').focus();
      }
    }, false);
  };

  // ── La lista ──
  const renglonDe = (el) => estado.lista[Number(el.closest('tr').dataset.i)];
  cont.addEventListener('click', (e) => {
    const quitar = e.target.closest('.btn-quitar');
    if (!quitar || ajusteAplicando) return;
    estado.lista.splice(Number(quitar.closest('tr').dataset.i), 1);
    ajusteGuardar();
    pintar();
    $('aj-escaner').focus();
  });
  // La cantidad se corrige escribiendo encima, sin volver a dibujar la lista (se perdería el cursor)
  cont.addEventListener('input', (e) => {
    if (!e.target.classList.contains('aj-n')) return;
    const escrito = e.target.value.trim().replace(/[,\s]/g, '');
    const n = escrito === '' ? 0 : Number(escrito);
    if (!(n >= 0 && n <= AJUSTE_CANTIDAD_MAXIMA)) return;
    const r = renglonDe(e.target);
    r.cantidad = n;
    const celda = e.target.closest('tr').querySelector('.aj-queda');
    celda.textContent = queda(r);
    celda.classList.toggle('mal', malQueda(celda.textContent));
    ajusteGuardar();
    resumir();
  });
  cont.addEventListener('focusout', (e) => {
    if (e.target.classList.contains('aj-n') && e.target.isConnected) e.target.value = ajusteNum(renglonDe(e.target).cantidad);
  });
  cont.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && e.target.classList.contains('aj-n')) { e.preventDefault(); $('aj-escaner').focus(); }
  });

  $('aj-vaciar').onclick = () => {
    if (!estado.lista.length || !confirm('¿Quitar todo de la lista?\n\nNo se ha cambiado ninguna existencia.')) return;
    ajusteVaciar();
    $('aj-notas').value = '';
    aviso('');
    ajustarAccion();
  };

  // ── Rezagadas ──
  $('aj-rezagadas').onclick = async () => {
    if (!hayTienda()) return;
    const codti = estado.codti;
    let rezagadas;
    $('aj-rezagadas').disabled = true;
    try { rezagadas = await api('GET', `/api/inventario/ajustes/rezagados?codti=${codti}`, undefined, 30000); }
    catch (err) { aviso(errorDe(err), true); return; }
    finally { resumir(); }
    if (!sigueAqui() || estado.codti !== codti) return;
    if (!rezagadas.length) { alert(`En ${nombreTienda()} no hay nada marcado como rezagado.`); return; }
    const v = abrirVentana(`Rezagadas de ${nombreTienda()}`, `
      <div class="ayuda">${rezagadas.length} marcada(s) como rezagada(s). Marca las que quieras pasar a la lista; sin marcar ninguna pasan todas.</div>
      ${rezagadas.map((a, i) => `<label class="aj-opcion marca"><input type="checkbox" data-i="${i}">
        <span><strong>${escapar(a.nombre)}</strong><small>${escapar(ajusteClaveDe(a))} · hay ${ajusteNum(a.existencia)}</small></span></label>`).join('')}
      <div class="grupo-botones"><button type="button" class="btn btn-gris" id="aj-r-cerrar">Cerrar</button>
        <button type="button" class="btn btn-azul" id="aj-r-pasar">Pasar a la lista para quitar la marca</button></div>`);
    v.cuerpo.querySelector('#aj-r-cerrar').onclick = v.cerrar;
    v.cuerpo.querySelector('#aj-r-pasar').onclick = () => {
      let pasan = [...v.cuerpo.querySelectorAll('input:checked')].map(c => rezagadas[Number(c.dataset.i)]);
      if (!pasan.length) pasan = rezagadas;
      if (estado.lista.length && !confirm('¿Reemplazar la lista actual?\n\nLa lista que llevas se vaciará.')) return;
      v.cerrar();
      ajusteVaciar();
      estado.accion = 'QUITAR_REZAGADO';
      estado.lista = pasan.map(a => ({ articulo: a, cantidad: 1 }));
      ajusteGuardar();
      $('aj-accion').value = estado.accion;
      $('aj-notas').value = '';
      aviso('');
      ajustarAccion();
    };
  };

  // ── Aplicar ──
  $('aj-aplicar').onclick = async () => {
    const a = accion();
    if (!estado.lista.length || !estado.codti || pendientes || ajusteAplicando) return;
    const motivo = estado.motivo;
    const notas = estado.notas.trim();
    if (a.mueve && !motivo) { alert('Elige el motivo: queda registrado en el Control de mermas.'); $('aj-motivo').focus(); return; }
    if (a.mueve && motivo === 'Otro' && notas.length < 3) { alert('Con «Otro» explica en las notas qué pasó.'); $('aj-notas').focus(); return; }
    const problemas = [];
    for (const r of estado.lista) {
      if (estado.accion === 'INCREMENTAR' && r.articulo.equipo) problemas.push(`${r.articulo.nombre} ${r.articulo.imei}: los equipos se dan de alta en Equipos.`);
      if (a.mueve && r.cantidad <= 0) problemas.push(`${r.articulo.nombre}: falta la cantidad.`);
      if (estado.accion === 'DESCONTAR' && r.cantidad > (r.articulo.existencia || 0)) {
        problemas.push(`${r.articulo.nombre}: quieres descontar ${ajusteNum(r.cantidad)} y solo hay ${ajusteNum(r.articulo.existencia)}.`);
      }
    }
    if (problemas.length) { alert('Revisa la lista:\n\n' + problemas.slice(0, 8).join('\n')); return; }

    let detalle = estado.lista.slice(0, 10)
      .map(r => '• ' + r.articulo.nombre + (a.mueve ? `:  ${ajusteNum(r.articulo.existencia)} → ${queda(r)}` : '')).join('\n');
    if (estado.lista.length > 10) detalle += `\n… y ${estado.lista.length - 10} más`;
    detalle += '\n\n' + totales();
    if (a.mueve) detalle += `\nMotivo: ${motivo}${notas ? ' - ' + notas : ''}`;
    const tienda = nombreTienda();
    if (!confirm(`${a.texto} en ${tienda}\n\n${detalle}`)) return;

    const solicitud = {
      codti: estado.codti, accion: estado.accion, motivo: a.mueve ? motivo : null, notas: a.mueve && notas ? notas : null, folio: estado.folio,
      lineas: estado.lista.map(r => ({ codigo: r.articulo.codigo, imei: r.articulo.imei, cantidad: r.cantidad })),
    };
    const hecha = estado.accion;
    ajusteAplicando = true;
    resumir();
    let res = null, falla = null;
    try { res = await api('POST', '/api/inventario/ajustes', solicitud, 90000); }
    catch (err) {
      falla = err.network ? 'No llegó la respuesta del servidor y no se sabe si se aplicó. Revisa las existencias; si vuelves a aplicar esta misma lista, el sistema no la repite.' : err.message;
    }
    ajusteAplicando = false;
    if (res) ajusteVaciar();     // aunque ya se haya salido de la pantalla: esa lista no debe volver a aparecer
    if (!sigueAqui()) {
      // regresó a la pantalla mientras se aplicaba: se dibuja de nuevo con el resultado
      if (location.hash === '#/ajuste-existencias') render();
      return;
    }
    if (falla) { resumir(); alert('No se pudo aplicar: ' + falla); return; }
    const hecho = AJUSTES[hecha].mueve
      ? `${hecha === 'DESCONTAR' ? 'Descontadas' : 'Incrementadas'} ${ajusteNum(res.piezas)} pieza(s) en ${tienda}`
      : `${hecha === 'MARCAR_REZAGADO' ? 'Marcados como rezagados' : 'Sin marca de rezagado'} ${res.articulos} artículo(s) en ${tienda}`;
    $('aj-notas').value = '';
    ajustarAccion();
    aviso(hecho + '.', false);
    mostrarMensaje(root, hecho + '.', 'ok');
    window.scrollTo(0, 0);
    $('aj-escaner').focus({ preventScroll: true });
  };

  ajustarAccion();
  try { tiendas = (await api('GET', '/api/tiendas')).filter(t => t.activo !== false); }
  catch (err) { if (sigueAqui()) aviso('No se pudieron cargar las sucursales: ' + errorDe(err), true); return; }
  if (!sigueAqui()) return;
  $('aj-tienda').insertAdjacentHTML('beforeend', tiendas.map(t => `<option value="${t.codti}">${escapar(t.nombre)}</option>`).join(''));
  $('aj-tienda').value = estado.codti || '';
  if (estado.codti) {
    if (estado.lista.length) aviso('Aquí sigue la lista que tenías sin aplicar. «Hay» es lo que había al capturarla; al aplicar se revisa otra vez.');
    $('aj-escaner').focus();
  }
}
