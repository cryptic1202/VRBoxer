package com.example.vr

import android.opengl.GLES20

class LitMeshProgram {
  val programId: Int
  val aPosition: Int
  val aNormal: Int
  val uMvpMatrix: Int
  val uModelMatrix: Int
  val uColor: Int
  val uLightDir: Int
  val uAmbient: Int
  val uEmissive: Int

  init {
    val vertexShader = """
      uniform mat4 uMvpMatrix;
      uniform mat4 uModelMatrix;
      attribute vec3 aPosition;
      attribute vec3 aNormal;
      varying vec3 vWorldNormal;
      void main() {
        vWorldNormal = normalize(mat3(uModelMatrix) * aNormal);
        gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
      }
    """.trimIndent()

    val fragmentShader = """
      precision mediump float;
      uniform vec4 uColor;
      uniform vec3 uLightDir;
      uniform float uAmbient;
      uniform float uEmissive;
      varying vec3 vWorldNormal;
      void main() {
        float diff = max(dot(normalize(vWorldNormal), normalize(uLightDir)), 0.0);
        float rim = pow(1.0 - abs(vWorldNormal.z), 2.2) * 0.28;
        float light = uAmbient + diff * (1.0 - uAmbient) + uEmissive + rim;
        gl_FragColor = vec4(uColor.rgb * light, uColor.a);
      }
    """.trimIndent()

    programId = linkProgram(vertexShader, fragmentShader)
    aPosition = GLES20.glGetAttribLocation(programId, "aPosition")
    aNormal = GLES20.glGetAttribLocation(programId, "aNormal")
    uMvpMatrix = GLES20.glGetUniformLocation(programId, "uMvpMatrix")
    uModelMatrix = GLES20.glGetUniformLocation(programId, "uModelMatrix")
    uColor = GLES20.glGetUniformLocation(programId, "uColor")
    uLightDir = GLES20.glGetUniformLocation(programId, "uLightDir")
    uAmbient = GLES20.glGetUniformLocation(programId, "uAmbient")
    uEmissive = GLES20.glGetUniformLocation(programId, "uEmissive")
  }
}

class TexturedQuadProgram {
  val programId: Int
  val aPosition: Int
  val aTexCoord: Int
  val uMvpMatrix: Int
  val uTexture: Int
  val uTint: Int

  init {
    val vertexShader = """
      uniform mat4 uMvpMatrix;
      attribute vec3 aPosition;
      attribute vec2 aTexCoord;
      varying vec2 vTexCoord;
      void main() {
        vTexCoord = aTexCoord;
        gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
      }
    """.trimIndent()

    val fragmentShader = """
      precision mediump float;
      uniform sampler2D uTexture;
      uniform vec4 uTint;
      varying vec2 vTexCoord;
      void main() {
        vec4 tex = texture2D(uTexture, vTexCoord);
        gl_FragColor = tex * uTint;
      }
    """.trimIndent()

    programId = linkProgram(vertexShader, fragmentShader)
    aPosition = GLES20.glGetAttribLocation(programId, "aPosition")
    aTexCoord = GLES20.glGetAttribLocation(programId, "aTexCoord")
    uMvpMatrix = GLES20.glGetUniformLocation(programId, "uMvpMatrix")
    uTexture = GLES20.glGetUniformLocation(programId, "uTexture")
    uTint = GLES20.glGetUniformLocation(programId, "uTint")
  }
}

private fun compileShader(type: Int, source: String): Int {
  val shader = GLES20.glCreateShader(type)
  GLES20.glShaderSource(shader, source)
  GLES20.glCompileShader(shader)
  return shader
}

private fun linkProgram(vsSource: String, fsSource: String): Int {
  val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSource)
  val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSource)
  val program = GLES20.glCreateProgram()
  GLES20.glAttachShader(program, vs)
  GLES20.glAttachShader(program, fs)
  GLES20.glLinkProgram(program)
  GLES20.glDeleteShader(vs)
  GLES20.glDeleteShader(fs)
  return program
}
