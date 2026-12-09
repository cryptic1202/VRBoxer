package com.example.vr

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class LitMesh(
  val vertexBuffer: FloatBuffer,
  val normalBuffer: FloatBuffer,
  val vertexCount: Int,
) {
  fun draw(program: LitMeshProgram) {
    vertexBuffer.position(0)
    GLES20.glEnableVertexAttribArray(program.aPosition)
    GLES20.glVertexAttribPointer(program.aPosition, 3, GLES20.GL_FLOAT, false, 0, vertexBuffer)

    normalBuffer.position(0)
    GLES20.glEnableVertexAttribArray(program.aNormal)
    GLES20.glVertexAttribPointer(program.aNormal, 3, GLES20.GL_FLOAT, false, 0, normalBuffer)

    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)

    GLES20.glDisableVertexAttribArray(program.aPosition)
    GLES20.glDisableVertexAttribArray(program.aNormal)
  }
}

class TexturedMesh(
  val vertexBuffer: FloatBuffer,
  val uvBuffer: FloatBuffer,
  val vertexCount: Int,
) {
  fun draw(program: TexturedQuadProgram) {
    vertexBuffer.position(0)
    GLES20.glEnableVertexAttribArray(program.aPosition)
    GLES20.glVertexAttribPointer(program.aPosition, 3, GLES20.GL_FLOAT, false, 0, vertexBuffer)

    uvBuffer.position(0)
    GLES20.glEnableVertexAttribArray(program.aTexCoord)
    GLES20.glVertexAttribPointer(program.aTexCoord, 2, GLES20.GL_FLOAT, false, 0, uvBuffer)

    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)

    GLES20.glDisableVertexAttribArray(program.aPosition)
    GLES20.glDisableVertexAttribArray(program.aTexCoord)
  }
}

object VrGeometry {

  fun createSphereMesh(stacks: Int = 12, slices: Int = 18): LitMesh {
    val verts = ArrayList<Float>(stacks * slices * 18)
    val norms = ArrayList<Float>(stacks * slices * 18)

    for (i in 0 until stacks) {
      val phi1 = -PI * 0.5 + PI * (i.toDouble() / stacks)
      val phi2 = -PI * 0.5 + PI * ((i + 1).toDouble() / stacks)

      for (j in 0 until slices) {
        val theta1 = 2.0 * PI * (j.toDouble() / slices)
        val theta2 = 2.0 * PI * ((j + 1).toDouble() / slices)

        val p1 = spherePoint(phi1, theta1)
        val p2 = spherePoint(phi2, theta1)
        val p3 = spherePoint(phi2, theta2)
        val p4 = spherePoint(phi1, theta2)

        addTri(verts, norms, p1, p2, p3)
        addTri(verts, norms, p1, p3, p4)
      }
    }
    return LitMesh(toFloatBuffer(verts), toFloatBuffer(norms), verts.size / 3)
  }

  fun createCylinderMesh(slices: Int = 14): LitMesh {
    val verts = ArrayList<Float>(slices * 36)
    val norms = ArrayList<Float>(slices * 36)

    for (j in 0 until slices) {
      val a1 = 2.0 * PI * (j.toDouble() / slices)
      val a2 = 2.0 * PI * ((j + 1).toDouble() / slices)
      val x1 = cos(a1).toFloat()
      val z1 = sin(a1).toFloat()
      val x2 = cos(a2).toFloat()
      val z2 = sin(a2).toFloat()

      // Side quad (-0.5..+0.5 Y)
      val b1 = floatArrayOf(x1, -0.5f, z1)
      val t1 = floatArrayOf(x1, 0.5f, z1)
      val t2 = floatArrayOf(x2, 0.5f, z2)
      val b2 = floatArrayOf(x2, -0.5f, z2)

      val n1 = floatArrayOf(x1, 0f, z1)
      val n2 = floatArrayOf(x2, 0f, z2)

      addVert(verts, norms, b1, n1)
      addVert(verts, norms, t1, n1)
      addVert(verts, norms, t2, n2)

      addVert(verts, norms, b1, n1)
      addVert(verts, norms, t2, n2)
      addVert(verts, norms, b2, n2)

      // Top cap
      val topCenter = floatArrayOf(0f, 0.5f, 0f)
      val topNormal = floatArrayOf(0f, 1f, 0f)
      addVert(verts, norms, topCenter, topNormal)
      addVert(verts, norms, t2, topNormal)
      addVert(verts, norms, t1, topNormal)

      // Bottom cap
      val botCenter = floatArrayOf(0f, -0.5f, 0f)
      val botNormal = floatArrayOf(0f, -1f, 0f)
      addVert(verts, norms, botCenter, botNormal)
      addVert(verts, norms, b1, botNormal)
      addVert(verts, norms, b2, botNormal)
    }

    return LitMesh(toFloatBuffer(verts), toFloatBuffer(norms), verts.size / 3)
  }

  fun createBoxMesh(): LitMesh {
    val verts = ArrayList<Float>(108)
    val norms = ArrayList<Float>(108)

    fun face(
      v0: FloatArray, v1: FloatArray, v2: FloatArray, v3: FloatArray,
      n: FloatArray,
    ) {
      addVert(verts, norms, v0, n)
      addVert(verts, norms, v1, n)
      addVert(verts, norms, v2, n)
      addVert(verts, norms, v0, n)
      addVert(verts, norms, v2, n)
      addVert(verts, norms, v3, n)
    }

    val p000 = floatArrayOf(-0.5f, -0.5f, -0.5f)
    val p100 = floatArrayOf(0.5f, -0.5f, -0.5f)
    val p110 = floatArrayOf(0.5f, 0.5f, -0.5f)
    val p010 = floatArrayOf(-0.5f, 0.5f, -0.5f)
    val p001 = floatArrayOf(-0.5f, -0.5f, 0.5f)
    val p101 = floatArrayOf(0.5f, -0.5f, 0.5f)
    val p111 = floatArrayOf(0.5f, 0.5f, 0.5f)
    val p011 = floatArrayOf(-0.5f, 0.5f, 0.5f)

    face(p001, p101, p111, p011, floatArrayOf(0f, 0f, 1f))   // Front
    face(p100, p000, p010, p110, floatArrayOf(0f, 0f, -1f))  // Back
    face(p011, p111, p110, p010, floatArrayOf(0f, 1f, 0f))   // Top
    face(p000, p100, p101, p001, floatArrayOf(0f, -1f, 0f))  // Bottom
    face(p101, p100, p110, p111, floatArrayOf(1f, 0f, 0f))   // Right
    face(p000, p001, p011, p010, floatArrayOf(-1f, 0f, 0f))  // Left

    return LitMesh(toFloatBuffer(verts), toFloatBuffer(norms), verts.size / 3)
  }

  fun createTexturedQuadMesh(): TexturedMesh {
    // Unit quad centered at origin in XY plane (-0.5..0.5), facing +Z toward camera
    val verts = floatArrayOf(
      -0.5f, -0.5f, 0f,
      0.5f, -0.5f, 0f,
      0.5f, 0.5f, 0f,
      -0.5f, -0.5f, 0f,
      0.5f, 0.5f, 0f,
      -0.5f, 0.5f, 0f
    )
    // Android Bitmap top is V=0, bottom is V=1
    val uvs = floatArrayOf(
      0f, 1f,
      1f, 1f,
      1f, 0f,
      0f, 1f,
      1f, 0f,
      0f, 0f
    )
    return TexturedMesh(toFloatBuffer(verts.toList()), toFloatBuffer(uvs.toList()), 6)
  }

  private fun spherePoint(phi: Double, theta: Double): FloatArray {
    val c = cos(phi)
    return floatArrayOf(
      (c * cos(theta)).toFloat(),
      sin(phi).toFloat(),
      (c * sin(theta)).toFloat()
    )
  }

  private fun addTri(
    verts: MutableList<Float>,
    norms: MutableList<Float>,
    p1: FloatArray,
    p2: FloatArray,
    p3: FloatArray,
  ) {
    addVert(verts, norms, p1, p1)
    addVert(verts, norms, p2, p2)
    addVert(verts, norms, p3, p3)
  }

  private fun addVert(
    verts: MutableList<Float>,
    norms: MutableList<Float>,
    pos: FloatArray,
    norm: FloatArray,
  ) {
    verts.add(pos[0]); verts.add(pos[1]); verts.add(pos[2])
    norms.add(norm[0]); norms.add(norm[1]); norms.add(norm[2])
  }

  private fun toFloatBuffer(list: List<Float>): FloatBuffer {
    val bb = ByteBuffer.allocateDirect(list.size * 4).order(ByteOrder.nativeOrder())
    val fb = bb.asFloatBuffer()
    for (v in list) fb.put(v)
    fb.position(0)
    return fb
  }
}
