# Arquitectura de Microservicios: Pedidos e Inventario

Este proyecto contiene dos microservicios que se comunican de forma asíncrona/síncrona a través de **RabbitMQ** y una **API Core**:
1. **Order Service** (FastAPI / Python) - Puerto `8000`
2. **Inventory Service** (Spring Boot / Java) - Puerto `8080`

---

## 🔄 Flujo de Comunicación y Concurrencia (E2E)

Para soportar alta demanda y múltiples peticiones concurrentes, la comunicación implementa un mecanismo de **Correlation ID** (Identificador de correlación único) encapsulado en las cargas útiles de los eventos.

```mermaid
sequenceDiagram
    autonumber
    Client->>Order Service: POST /orders {product_id, quantity}
    Note over Order Service: Genera UUID único (Correlation ID)<br/>y crea orden en estado PENDING
    Order Service->>Core API: POST /events/log (event_type_id: 2, payload: {"id": product_id, "correlation_id": UUID})
    Note over Order Service: Guarda el ID en un mapa interno y espera respuesta
    Core API->>RabbitMQ (stock-service.requests): Redirecciona el evento 2
    RabbitMQ (stock-service.requests)->>Inventory Service: Consume el evento
    Note over Inventory Service: Procesa stock y extrae el Correlation ID
    Inventory Service->>Core API: POST /events/log (event_type_id: 3, payload: {"status": "OK", "correlation_id": UUID})
    Core API->>RabbitMQ (payment-service.responses): Redirecciona el evento 3
    RabbitMQ (payment-service.responses)->>Order Service: Consume la respuesta
    Note over Order Service: Busca el Correlation ID en el mapa de pendientes<br/>y resuelve la petición del cliente específica
    Order Service->>Client: Retorna 200 OK (o 422 si falló la reserva)
```

---

## 📦 Tabla de Productos (Pruebas en Inventario)

El servicio de inventario inicializa en memoria la siguiente lista de productos de prueba para validar todos los escenarios de respuesta:

| ID del Producto | Nombre | Stock Inicial | Comportamiento Esperado | Código HTTP |
| :--- | :--- | :--- | :--- | :--- |
| **`prod-101`** | Laptop | **`5`** | Reserva exitosa (`STOCK_RESERVED`) | `200 OK` |
| **`prod-102`** | Keyboard | **`0`** | Sin stock (`OUT_OF_STOCK`) | `422 Unprocessable Content` |
| **`prod-103`** | Mouse | **`10`** | Reserva exitosa (`STOCK_RESERVED`) | `200 OK` |

*Cualquier otro ID de producto (ej. `prod-999`) resultará en un error de producto no encontrado (`PRODUCT_NOT_FOUND`) con un código `422` en el flujo de pedidos (o `404` al consultar directamente al inventario).*

---

## 🛠️ Cómo Levantar los Proyectos

### 1. Servicio de Pedidos (Order Service)

Desde la raíz del proyecto, ejecuta en tu terminal:

```powershell
# 1. Entrar al directorio
cd order-service

# 2. Iniciar el servidor FastAPI
.venv\Scripts\uvicorn app.main:app --host 127.0.0.1 --port 8000
```
*El servicio cargará de forma automática las variables de entorno de su respectivo archivo `.env`.*

---

### 2. Servicio de Inventario (Inventory Service)

Dado que requiere las variables de entorno para inicializarse, ejecuta los siguientes comandos en tu terminal:

**En PowerShell (Recomendado):**
```powershell
# 1. Entrar al directorio
cd inventory-service

# 2. Cargar variables del .env en la consola actual
Get-Content .env | ForEach-Object { $name, $value = $_.Split('=', 2); [System.Environment]::SetEnvironmentVariable($name, $value, [System.EnvironmentVariableTarget]::Process) }

# 3. Levantar con Maven
..\apache-maven-3.9.6\bin\mvn spring-boot:run
```

**En Git Bash / WSL / Linux:**
```bash
cd inventory-service
export $(cat .env | xargs)
../apache-maven-3.9.6/bin/mvn spring-boot:run
```

---

## 📡 Cómo Interactuar y Probar

### 1. Documentación Visual (Swagger UI)
Una vez levantado el servicio de pedidos, puedes ingresar a:
👉 **[http://127.0.0.1:8000/docs](http://127.0.0.1:8000/docs)** para probar los endpoints interactivamente desde el navegador.

### 2. Consola de Comandos (PowerShell / Terminal)

#### Crear un Pedido Exitoso (`prod-101`):
```powershell
Invoke-RestMethod -Uri http://127.0.0.1:8000/orders -Method Post -ContentType "application/json" -Body '{"product_id": "prod-101", "quantity": 1}'
```
*Respuesta esperada: `200 OK` con `"status": "STOCKED"`.*

#### Crear un Pedido sin Stock (`prod-102`):
```powershell
Invoke-RestMethod -Uri http://127.0.0.1:8000/orders -Method Post -ContentType "application/json" -Body '{"product_id": "prod-102", "quantity": 1}'
```
*Respuesta esperada: `422 Unprocessable Content` (Stock reservation failed).*

#### Listar Pedidos de la sesión:
```powershell
Invoke-RestMethod -Uri http://127.0.0.1:8000/orders -Method Get
```

#### Consultar Stock Actual de Inventario:
```powershell
Invoke-RestMethod -Uri http://localhost:8080/products -Method Get
```
