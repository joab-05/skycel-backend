/* Editar artículos (solo administradores): se escribe o escanea el código (o el IMEI de un equipo) y salen los mismos campos del
   alta para corregirlos. Lo del artículo vale para todas las sucursales; lo de sucursal se cambia en una o en todas. Solo viaja
   lo que se cambió. Es el mismo módulo de JSystem (usa /api/articulos/edicion). Usa las funciones comunes de app.js. */

const puedeEditarArticulos = () => {
  const s = Sesion.obtener();
  return !!s && SUPERIOR.includes(s.rol) && Sesion.tiene('INVENTARIO_EDITAR');
};

async function pantallaEditarArticulos(param) {
  if (!puedeEditarArticulos()) { root.innerHTML = '<div class="tarjeta">Solo un administrador puede editar artículos.</div>'; return; }
  root.innerHTML = `
    ${cabeceraPantalla(ic('clipboard-pen') + ' Editar artículos', 'Equipos, accesorios, servicios y refacciones: busca por código y corrige')}
    <div class="tarjeta">
      <form id="ea-buscar" class="fila" autocomplete="off">
        <input id="ea-codigo" placeholder="Código del artículo, o IMEI de un equipo" style="flex:1; margin:0;">
        <button class="btn btn-azul" style="flex:0 0 auto; margin:0; width:auto;">${ic('search')} Buscar</button>
      </form>
    </div>
    <div id="ea-contenido"><div class="ayuda">Escribe o escanea el código de un artículo para corregir su código, nombre, color, precios y demás datos.</div></div>`;

  const campoCodigo = document.getElementById('ea-codigo');
  const contenido = document.getElementById('ea-contenido');
  const sigueAqui = () => document.getElementById('ea-contenido') === contenido;
  const errorDe = (err) => err.network ? 'Sin conexión con el servidor.' : err.message;
  const avisar = (texto, tipo) => mostrarMensaje(root, texto, tipo);

  let categorias, proveedores, colores, secciones = [];
  try {
    [categorias, proveedores, colores] = await Promise.all([cargarCategorias(), api('GET', '/api/catalogos/proveedores'), api('GET', '/api/catalogos/colores')]);
  } catch (err) {
    if (sigueAqui()) contenido.innerHTML = `<div class="mensaje error">${escapar(errorDe(err))}</div>`;
    return;
  }
  try { secciones = await api('GET', '/api/catalogos/secciones'); } catch { /* sin secciones se edita lo demás */ }
  if (!sigueAqui()) return;
  const porNombre = (campo) => (a, b) => (a[campo] || '').localeCompare(b[campo] || '', 'es');
  proveedores = proveedores.slice().sort(porNombre('nombreCorto'));
  colores = colores.slice().sort(porNombre('nombre'));
  const verCostos = Sesion.tiene('COSTOS_VER');

  let ficha = null;           // lo que mandó el servidor
  let descripciones = [];     // las de la categoría elegida
  let pedidoDescripciones = 0;

  const $ = (id) => document.getElementById(id);
  const opcion = (valor, texto, marcada) => `<option value="${escapar(valor)}" ${marcada ? 'selected' : ''}>${escapar(texto)}</option>`;
  const igual = (valores) => !valores.length || !valores.every(v => v === valores[0]) ? null : valores[0];
  const rango = (en, costo) => {
    const min = en.map(x => costo ? x.costoMinimo : x.precioMinimo).filter(v => v != null);
    const max = en.map(x => costo ? x.costoMaximo : x.precioMaximo).filter(v => v != null);
    if (!min.length) return '—';
    const a = Math.min(...min), b = Math.max(...max);
    return a === b ? formatoDinero(a) : formatoDinero(a) + ' – ' + formatoDinero(b);
  };
  /** El precio (o costo) que comparten todas las sucursales elegidas, o null. */
  const comun = (en, costo) => igual(en.flatMap(x => costo ? [x.costoMinimo ?? null, x.costoMaximo ?? null] : [x.precioMinimo ?? null, x.precioMaximo ?? null]));
  const alcance = () => {
    const codti = Number($('ea-alcance').value) || null;
    return codti ? ficha.sucursales.filter(x => x.codti === codti) : ficha.sucursales;
  };
  const lista = (codigos) => codigos.length > 6 ? `${codigos.slice(0, 6).join(', ')} y ${codigos.length - 6} más`
    : codigos.length === 1 ? codigos[0] : `${codigos.slice(0, -1).join(', ')} y ${codigos[codigos.length - 1]}`;
  const nombreCondicion = (c) => c === 'SEMINUEVO' ? 'Seminuevo' : c === 'REACONDICIONADO' ? 'Reacondicionado' : 'Nuevo';
  const nombreTipo = (t) => t === 'CELULAR' || t === 'TABLET' ? 'Equipo' : t === 'SERVICIO' ? 'Servicio' : t === 'REFACCION' ? 'Refacción' : 'Accesorio';

  const hoja = () => Number($('ea-sub2').value) || Number($('ea-sub1').value) || null;
  const nombreQueQuedara = () => {
    if (!hoja()) return '—';
    const d = $('ea-descripcion').value;
    const texto = d === 'misma' ? ficha.nombreProducto : descripciones.find(x => String(x.id) === d)?.nombre;
    const color = colores.find(x => String(x.id) === $('ea-color').value)?.nombre;
    return nombreArmadoDeArticulo(categorias, hoja(), texto, color) || '—';
  };

  // ── Cambios ───────────────────────────────────────────────────────────────

  /** Solo lo que es distinto de como está hoy. */
  function cambios() {
    const f = ficha, c = { codigo: f.codigo };
    if (!f.equipo) {
      const codigo = $('ea-nuevo-codigo').value.trim();
      if (codigo && codigo.toUpperCase() !== (f.codigo || '').toUpperCase()) c.nuevoCodigo = codigo.toUpperCase();
    }
    if (f.unidad) {
      c.imei = f.unidad.imei;
      const imei = $('ea-imei').value.trim();
      if (imei && imei.toUpperCase() !== f.unidad.imei.toUpperCase()) c.nuevoImei = imei.toUpperCase();
      if ($('ea-condicion').value !== f.unidad.condicion) c.condicion = $('ea-condicion').value;
    }
    const idHoja = hoja();
    const otraCategoria = idHoja != null && f.idCategoria != null && idHoja !== f.idCategoria;
    if (otraCategoria) c.idCategoria = idHoja;
    const desc = $('ea-descripcion');
    if (!desc.disabled && desc.value !== 'misma') {
      if (desc.value === '') {
        if (f.nombreProducto != null) c.nombreProducto = '';
      } else {
        const d = descripciones.find(x => String(x.id) === desc.value);
        if (d && (otraCategoria || d.nombre.toLowerCase() !== (f.nombreProducto || '').toLowerCase())) c.idDescripcion = d.id;
      }
    }
    const color = $('ea-color').value;
    if (color === '') { if (f.idColor != null) c.sinColor = true; }
    else if (Number(color) !== f.idColor) c.idColor = Number(color);
    const garantia = $('ea-garantia').value.trim();
    if (/^\d+$/.test(garantia) && Number(garantia) !== (f.diasGarantia ?? 0)) c.diasGarantia = Number(garantia);
    if (f.tipo === 'SERVICIO' && $('ea-reparacion').checked !== f.paraReparacion) c.paraReparacion = $('ea-reparacion').checked;

    // por sucursal
    const codti = Number($('ea-alcance').value) || null;
    const en = alcance();
    if (codti) c.codti = codti;
    const numero = (id) => { const v = $(id)?.value.trim(); return v === '' || v == null || isNaN(Number(v)) ? null : Number(v); };
    const precio = numero('ea-precio');
    if (precio != null && precio !== comun(en, false)) c.precio = precio;
    const costo = verCostos ? numero('ea-costo') : null;
    if (costo != null && costo !== comun(en, true)) c.costo = costo;
    const minimo = numero('ea-minimo');
    if (minimo != null && minimo !== igual(en.map(x => x.stockMinimo == null ? null : Number(x.stockMinimo)))) c.stockMinimo = minimo;
    const prov = Number($('ea-proveedor').value) || null;
    if (prov && prov !== igual(en.map(x => x.idProveedor ?? null))) c.idProveedor = prov;
    const seccion = Number($('ea-seccion').value) || null;
    if (codti && seccion && seccion !== igual(en.map(x => x.idSeccion ?? null))) c.idSeccion = seccion;

    if (f.otrosColores.length && $('ea-colores').checked) c.todosLosColores = true;
    if (f.compartidoCon.length) {
      if (!soloEsteCodigo()) c.todaLaFicha = true;
      else if ($('ea-separar').checked) c.separar = true;
    }
    return c;
  }

  /** Los cambios en palabras, para confirmar antes de guardar. */
  function resumen(c) {
    const l = [], f = ficha;
    const donde = c.codti ? 'solo en ' + (f.sucursales.find(x => x.codti === c.codti)?.tienda || 'esa sucursal') : 'en todas las sucursales';
    if (c.nuevoCodigo) l.push(`Código: ${f.codigo} → ${c.nuevoCodigo} (las etiquetas ya impresas dejan de servir)`);
    if (c.nuevoImei) l.push(`IMEI / Serie: ${c.imei} → ${c.nuevoImei}`);
    if (c.condicion) l.push('Condición: ' + nombreCondicion(c.condicion));
    const nombre = c.idCategoria != null || c.idDescripcion != null || c.nombreProducto != null || c.idColor != null || c.sinColor != null;
    if (c.separar) l.push(`Separar ${f.codigo} de ${lista(f.compartidoCon)} en su propia ficha`);
    if (nombre || (c.separar && nombreQueQuedara() !== f.nombre)) l.push(`Nombre: ${f.nombre} → ${nombreQueQuedara()}`);
    if (c.diasGarantia != null) l.push(`Garantía: ${c.diasGarantia} día(s)`);
    if (c.paraReparacion != null) l.push(c.paraReparacion ? 'Pasa a ser mano de obra del taller' : 'Pasa a ser un servicio que se cobra en caja');
    if (c.precio != null) l.push(`Precio de venta: ${rango(alcance(), false)} → ${formatoDinero(c.precio)}, ${donde}`);
    if (c.costo != null) l.push(`Precio de compra: ${rango(alcance(), true)} → ${formatoDinero(c.costo)}, ${donde}`);
    if (c.stockMinimo != null) l.push(`Stock mínimo: ${c.stockMinimo}, ${donde}`);
    if (c.idProveedor != null) l.push(`Proveedor: ${proveedores.find(p => p.id === c.idProveedor)?.nombreCorto || ''}, ${donde}`);
    if (c.idSeccion != null) l.push(`Sección: ${secciones.find(x => x.id === c.idSeccion)?.nombre || ''}, ${donde}`);
    return l;
  }

  // ── Ficha compartida ──────────────────────────────────────────────────────

  const soloEsteCodigo = () => ficha.compartidoCon.length > 0 && $('ea-aplicar').value === 'solo';

  /** Cambiar algo de la ficha para un solo código obliga a separarlo: la casilla queda marcada y se explica. */
  function revisarCompartida() {
    if (!ficha.compartidoCon.length) return;
    const solo = soloEsteCodigo();
    const c = cambios();
    const obliga = solo && ['idCategoria', 'idDescripcion', 'nombreProducto', 'idColor', 'sinColor', 'diasGarantia', 'paraReparacion'].some(k => c[k] != null);
    const chk = $('ea-separar');
    $('ea-separar-fila').style.display = solo ? '' : 'none';
    if (obliga) chk.checked = true;
    else if (chk.disabled) chk.checked = false;   // se marcó sola y ya no hace falta
    chk.disabled = obliga;
    $('ea-separar-ayuda').textContent = !solo ? 'Lo que cambies, también precios y costos, se aplica a todos esos códigos.'
      : chk.checked ? 'Quedará en su propia ficha, con sus ventas y su historial. Necesita un nombre que no tenga otro artículo: revisa «Quedará como».'
        : `Precios, costo, proveedor, sección y mínimo cambian solo en ${ficha.codigo}.`;
  }

  function alCambiar() {
    $('ea-vista').textContent = nombreQueQuedara();
    revisarCompartida();
    const n = resumen(cambios()).length;
    $('ea-guardar').disabled = $('ea-descartar').disabled = n === 0;
    $('ea-estado').textContent = n ? `${n} ${n === 1 ? 'cambio' : 'cambios'} sin guardar` : '';
  }

  // ── Pantalla ──────────────────────────────────────────────────────────────

  /** Los datos de la sucursal elegida; si entre sucursales no coinciden, el campo queda vacío y no se toca. */
  function llenarSucursal() {
    const en = alcance();
    const codti = Number($('ea-alcance').value) || null;
    const monto = (id, costo) => {
      const campo = $(id);
      if (!campo) return;
      const v = comun(en, costo), r = rango(en, costo);
      campo.value = v == null ? '' : v;
      campo.placeholder = v == null && r !== '—' ? `Varía: ${r} (vacío = sin cambio)` : '';
    };
    monto('ea-precio', false);
    monto('ea-costo', true);
    if ($('ea-minimo')) {
      const m = igual(en.map(x => x.stockMinimo == null ? null : Number(x.stockMinimo)));
      $('ea-minimo').value = m == null ? '' : m;
      $('ea-minimo').placeholder = m == null ? 'Varía (vacío = sin cambio)' : '';
    }
    const prov = igual(en.map(x => x.idProveedor ?? null));
    $('ea-proveedor').innerHTML = opcion('', '(sin cambio)') + proveedores.map(p => opcion(p.id, p.nombreCorto, p.id === prov)).join('');
    const sec = igual(en.map(x => x.idSeccion ?? null));
    const deLaTienda = codti ? secciones.filter(x => x.codti === codti).sort(porNombre('nombre')) : [];
    $('ea-seccion').innerHTML = opcion('', !codti ? 'Elige una sucursal para cambiarla' : deLaTienda.length ? '(sin sección)' : 'Esa sucursal no tiene secciones')
      + deLaTienda.map(x => opcion(x.id, x.nombre, x.id === sec)).join('');
    $('ea-seccion').disabled = !codti || !deLaTienda.length;
  }

  async function llenarDescripciones(elegir) {
    const idHoja = hoja(), pedido = ++pedidoDescripciones, f = ficha;
    const sel = $('ea-descripcion');
    $('ea-nueva-descripcion').disabled = !idHoja;
    if (!idHoja) return;
    sel.disabled = true;
    const encontradas = await cargarDescripciones(idHoja);
    if (pedido !== pedidoDescripciones || f !== ficha || !sigueAqui()) return;   // ya se cambió de categoría o de artículo
    descripciones = encontradas;
    const marcada = descripciones.find(d => d.id === elegir) || descripciones.find(d => d.id === f.idDescripcion)
      || descripciones.find(d => d.nombre.toLowerCase() === (f.nombreProducto || '').toLowerCase());
    // si la descripción actual no está en la lista de la categoría elegida, se conserva su texto
    const misma = !marcada && f.nombreProducto != null;
    sel.innerHTML = opcion('', '(sin descripción)') + (misma ? opcion('misma', f.nombreProducto, true) : '')
      + descripciones.map(d => opcion(d.id, d.nombre, marcada && d.id === marcada.id)).join('');
    sel.disabled = false;
    alCambiar();
  }

  function llenarSubcategorias(idSub1, idSub2) {
    const principal = Number($('ea-principal').value) || null;
    const subs1 = principal ? hijosDeCategoria(categorias, principal).slice().sort(porNombre('nombre')) : [];
    const s1 = subs1.find(c => c.idcat === idSub1) || subs1[0];
    $('ea-sub1').innerHTML = subs1.map(c => opcion(c.idcat, c.nombre, c === s1)).join('');
    const subs2 = s1 ? hijosDeCategoria(categorias, s1.idcat).slice().sort(porNombre('nombre')) : [];
    $('ea-sub2').innerHTML = opcion('', '(ninguna)') + subs2.map(c => opcion(c.idcat, c.nombre, c.idcat === idSub2)).join('');
    llenarDescripciones();
  }

  /** Pone en el formulario los datos actuales del artículo. */
  function mostrar(f) {
    ficha = f;
    descripciones = [];
    const servicio = f.tipo === 'SERVICIO';
    const camino = f.idCategoria != null ? rutaDeCategoria(categorias, f.idCategoria) : [];
    const principales = categorias.filter(c => c.idCategoriaSuperior == null && c.tipo === f.tipo).sort((a, b) => a.idcat - b.idcat);
    const bloqueaImei = f.unidad && !['DISPONIBLE', 'DEBAJA', 'DEVUELTO'].includes(f.unidad.estado);

    contenido.innerHTML = `
      <h2 style="margin:6px 0 8px;">${escapar(f.nombre)} · ${nombreTipo(f.tipo)}</h2>
      ${f.compartidoCon.length ? `
      <div class="tarjeta">
        <strong>Comparte ficha con ${escapar(lista(f.compartidoCon))}: nombre, categoría, color y garantía son los mismos.</strong>
        <label>Aplicar a</label>
        <select id="ea-aplicar">${opcion('solo', 'Solo ' + f.codigo, true)}${opcion('todos', `Los ${f.compartidoCon.length + 1} códigos de la ficha`)}</select>
        <label class="casilla" id="ea-separar-fila"><input type="checkbox" id="ea-separar"> Separar este código en su propia ficha</label>
        <div class="ayuda" id="ea-separar-ayuda"></div>
      </div>` : ''}
      <div class="dos-cols">
        <div class="tarjeta">
          <h2>Datos del artículo</h2>
          <div class="ayuda">Son iguales en <strong>todas las sucursales</strong>.</div>
          ${f.equipo ? '' : `<label>Código</label><input id="ea-nuevo-codigo" maxlength="50" value="${escapar(f.codigo || '')}">`}
          ${f.unidad ? `<label>IMEI / Serie</label><input id="ea-imei" maxlength="20" value="${escapar(f.unidad.imei)}" ${bloqueaImei ? 'disabled' : ''}>
          <label>Condición</label><select id="ea-condicion">${['NUEVO', 'SEMINUEVO', 'REACONDICIONADO'].map(c => opcion(c, nombreCondicion(c), c === f.unidad.condicion)).join('')}</select>` : ''}
          <label>Categoría principal</label>
          <select id="ea-principal">${camino.length ? '' : opcion('', '(elige)')}${principales.map(c => opcion(c.idcat, c.nombre, camino[0] && c.idcat === camino[0].idcat)).join('')}</select>
          <label>Subcategoría 1</label><select id="ea-sub1"></select>
          <label>Subcategoría 2</label><select id="ea-sub2"></select>
          <label>Descripción</label>
          <div class="fila">
            <select id="ea-descripcion" style="flex:1;">${opcion('', '(sin descripción)')}</select>
            <button type="button" id="ea-nueva-descripcion" class="btn btn-azul btn-chico" style="flex:0 0 auto; width:auto;">+ Nueva</button>
          </div>
          <div id="ea-descripcion-form" class="oculto"></div>
          <label>Color</label>
          <select id="ea-color">${opcion('', '(sin color)')}${colores.map(c => opcion(c.id, c.nombre, c.id === f.idColor)).join('')}</select>
          <div class="ayuda" style="margin:6px 0;">Quedará como: <strong id="ea-vista">—</strong></div>
          <label>Garantía (días)</label>
          <input id="ea-garantia" type="number" inputmode="numeric" min="0" step="1" value="${f.diasGarantia ?? ''}" placeholder="0 = sin garantía">
          ${servicio ? `<label class="casilla"><input type="checkbox" id="ea-reparacion" ${f.paraReparacion ? 'checked' : ''}> Es mano de obra del taller (se agrega a las órdenes de reparación, no se cobra en caja)</label>` : ''}
          ${f.otrosColores.length ? `<label class="casilla"><input type="checkbox" id="ea-colores"> Aplicar también a los otros colores del modelo (${escapar(f.otrosColores.map(h => h.color || 'sin color').join(', '))})</label>` : ''}
        </div>
        <div class="tarjeta">
          <h2>Datos por sucursal</h2>
          <div class="ayuda">Solo se guarda lo que cambies.</div>
          <label>Aplicar en</label>
          <select id="ea-alcance">${opcion('', 'Todas las sucursales', true)}${f.sucursales.map(x => opcion(x.codti, 'Solo ' + x.tienda)).join('')}</select>
          <label>Precio de venta</label><input id="ea-precio" type="number" inputmode="decimal" step="0.01" min="0.01">
          ${verCostos ? '<label>Precio de compra</label><input id="ea-costo" type="number" inputmode="decimal" step="0.01" min="0">' : ''}
          <label>Proveedor</label><select id="ea-proveedor"></select>
          <label>Sección</label><select id="ea-seccion"></select>
          ${f.equipo || servicio ? '' : '<label>Stock mínimo</label><input id="ea-minimo" type="number" inputmode="numeric" step="1" min="0">'}
          <h2 style="margin-top:16px;">Cómo está hoy</h2>
          ${f.sucursales.length ? `<div class="man-tabla" style="overflow-x:auto;"><table class="tabla-simple">
            <thead><tr><th>Sucursal</th>${f.equipo ? '' : '<th>Código</th>'}<th>Venta</th>${verCostos ? '<th>Compra</th>' : ''}<th>Hay</th></tr></thead>
            <tbody>${f.sucursales.map(x => `<tr><td>${escapar(x.tienda)}</td>${f.equipo ? '' : `<td>${escapar(x.codigo || '—')}</td>`}<td>${rango([x], false)}</td>${verCostos ? `<td>${rango([x], true)}</td>` : ''}<td>${x.existencia == null ? '—' : Number(x.existencia)}</td></tr>`).join('')}</tbody>
          </table></div>` : '<div class="vacio">Sin existencias en ninguna sucursal.</div>'}
        </div>
      </div>
      <div class="tarjeta">
        <div id="ea-estado" class="ayuda"></div>
        <div class="grupo-botones">
          <button type="button" id="ea-guardar" class="btn btn-azul" disabled>${ic('circle-check')} Guardar cambios</button>
          <button type="button" id="ea-descartar" class="btn btn-gris" disabled>Descartar cambios</button>
        </div>
      </div>`;

    contenido.querySelectorAll('input, select').forEach(el => { el.oninput = alCambiar; el.onchange = alCambiar; });
    $('ea-principal').onchange = () => { llenarSubcategorias(); alCambiar(); };
    $('ea-sub1').onchange = () => { llenarSubcategorias(Number($('ea-sub1').value)); alCambiar(); };
    $('ea-sub2').onchange = () => { llenarDescripciones(); alCambiar(); };
    $('ea-alcance').onchange = () => { llenarSucursal(); alCambiar(); };
    $('ea-nueva-descripcion').onclick = () => {
      const c = categorias.find(x => x.idcat === hoja());
      if (c) formularioNuevaDescripcion($('ea-descripcion-form'), c, (d) => llenarDescripciones(d.id));
    };
    $('ea-descartar').onclick = () => mostrar(ficha);
    $('ea-guardar').onclick = guardar;

    llenarSucursal();
    llenarSubcategorias(camino[1]?.idcat, camino[2]?.idcat);
    alCambiar();
  }

  async function guardar() {
    const c = cambios();
    const l = resumen(c);
    if (!l.length) return;
    if (c.precio != null && c.precio <= 0) { avisar('El precio de venta debe ser mayor a $0.', 'error'); return; }
    let texto = '• ' + l.join('\n• ');
    if (c.todaLaFicha) texto += `\n\nSe aplica a ${ficha.codigo} y también a ${lista(ficha.compartidoCon)}, que comparten la ficha.`;
    else if (ficha.compartidoCon.length) texto += `\n\nSolo cambia ${ficha.codigo}; ${lista(ficha.compartidoCon)} ${ficha.compartidoCon.length === 1 ? 'se queda como está.' : 'se quedan como están.'}`;
    if (c.todosLosColores) texto += `\n\nTambién en los otros ${ficha.otrosColores.length} color(es) del modelo (el código y el color de cada uno no cambian).`;
    const costo = c.costo != null ? c.costo : comun(alcance(), true);
    if (c.precio != null && costo != null && c.precio < costo) texto += '\n\n⚠ El precio de venta queda por debajo del costo.';
    if (!confirm(`¿Guardar los cambios de «${ficha.nombre}»?\n\n${texto}`)) return;
    const boton = $('ea-guardar');
    boton.disabled = true;
    try {
      const r = await api('PUT', '/api/articulos/edicion/' + ficha.idprodmaster, c);
      if (!sigueAqui()) return;
      mostrar(r.ficha);
      avisar('Guardado: ' + r.ficha.nombre + (r.articulos > 1 ? ` y ${r.articulos - 1} color(es) más` : '') + (r.separado ? ' (quedó en su propia ficha)' : ''), 'ok');
      window.scrollTo(0, 0);
      campoCodigo.select();
    } catch (err) {
      boton.disabled = false;
      avisar('No se guardó nada. ' + errorDe(err), 'error');
      window.scrollTo(0, 0);
    }
  }

  async function buscar(texto) {
    const codigo = (texto || '').trim();
    if (!codigo) return;
    if (ficha && resumen(cambios()).length && !confirm(`Los cambios de «${ficha.nombre}» se perderán. ¿Buscar otro artículo sin guardar?`)) return;
    try {
      const f = await api('GET', '/api/articulos/edicion?codigo=' + encodeURIComponent(codigo));
      if (!sigueAqui()) return;
      mostrar(f);
      campoCodigo.select();
    } catch (err) {
      avisar(errorDe(err), 'error');
    }
  }

  $('ea-buscar').onsubmit = (e) => { e.preventDefault(); buscar(campoCodigo.value); };
  if (param) { campoCodigo.value = decodeURIComponent(param); buscar(campoCodigo.value); }
  else campoCodigo.focus();
}
