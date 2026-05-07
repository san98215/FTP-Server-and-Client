import java.net.*;
import java.util.HashMap;
import java.io.*;
import javax.net.SocketFactory;
import javax.net.ssl.SSLSocketFactory;

public class myftp {

	private Socket socket = null;
	private Socket threadSocket = null;
	private BufferedReader input = null;
	private DataOutputStream out = null;
	private DataInputStream in = null;
	private DataOutputStream out1 = null;
	private DataInputStream in1 = null;
	private boolean newThread = false;
	private String path;
	private static HashMap<Integer, ClientThread> threadList = new HashMap<>();

	private static final int BUF_SIZE = 8192;

	public myftp(String name, int nport, int tport, boolean tls) {
		SocketFactory factory = tls ? SSLSocketFactory.getDefault() : SocketFactory.getDefault();
		try {
			socket = factory.createSocket(name, nport);
			System.out.println("Connected");
			input = new BufferedReader(new InputStreamReader(System.in));
			out = new DataOutputStream(socket.getOutputStream());
			in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
		} catch (UnknownHostException uhe) {
			System.out.println(uhe);
		} catch (IOException ioe) {
			System.out.println(ioe);
		}

		String line = "";
		String msg = "";
		String[] msg1 = null;

		// Only the main thread ever touches out/in, so no synchronization is needed
		// on stream access. ClientThread exclusively uses out1/in1.
		while (!line.equals("quit")) {
			try {
				System.out.print("myftp> ");
				line = input.readLine();

				if (line.endsWith("&")) {
					newThread = true;
					msg1 = line.split(" ");
					if (msg1[0].equals("get") || msg1[0].equals("put")) {
						if (msg1[1].endsWith("&"))
							msg1[1] = msg1[1].substring(0, msg1[1].length() - 1);
					}
				}

				out.writeUTF(line);

				if (newThread) {
					path = in.readUTF();
					threadSocket = factory.createSocket(name, nport);
					out1 = new DataOutputStream(threadSocket.getOutputStream());
					in1 = new DataInputStream(new BufferedInputStream(threadSocket.getInputStream()));
				}

				msg = newThread ? in1.readUTF() : in.readUTF();

				if (!msg.equals("quit")) {
					if (msg.equals("terminate")) {
						int cmdID = in.readInt();
						if (threadList.get(cmdID) == null) {
							System.out.println("Command " + cmdID + " is not in operation.\n");
						} else {
							threadList.get(cmdID).setTerm(true);
							System.out.println("Command " + cmdID + " is terminating.\n");
						}
					} else if (!newThread && msg.equals("get")) {
						int cmdID = in.readInt();
						System.out.println("Command ID: " + cmdID);
						String fileName1 = in.readUTF();
						boolean fileExists = in.readBoolean();

						if (fileExists) {
							long totalSize = in.readLong();
							// Resume: send offset of any existing partial file.
							File existing = new File(fileName1);
							long resumeOffset = existing.exists() ? existing.length() : 0;
							if (resumeOffset >= totalSize) resumeOffset = 0;
							out.writeLong(resumeOffset);

							RandomAccessFile raf = new RandomAccessFile(fileName1, "rw");
							try {
								raf.seek(resumeOffset);
								byte[] buf = new byte[BUF_SIZE];
								long remaining = totalSize - resumeOffset;
								long received = resumeOffset;

								while (remaining > 0) {
									int chunk = (int) Math.min(buf.length, remaining);
									in.readFully(buf, 0, chunk);
									raf.write(buf, 0, chunk);
									remaining -= chunk;
									received += chunk;
									printProgress(fileName1, received, totalSize);
								}
							} finally {
								raf.close();
							}
							System.out.println("\nFile " + fileName1 + " has been downloaded.\n");
						} else {
							System.out.println("Error: File does not exist.\n");
						}
					} else if (!newThread && msg.equals("put")) {
						int cmdID = in.readInt();
						System.out.println("Command ID: " + cmdID);
						String fileName = in.readUTF();
						File file = new File(fileName);

						if (file.exists()) {
							long totalSize = file.length();
							out.writeBoolean(true);
							out.writeLong(totalSize);

							// Server tells us where to resume from.
							long resumeOffset = in.readLong();
							FileInputStream fis = new FileInputStream(file);
							try {
								if (resumeOffset > 0)
									fis.getChannel().position(resumeOffset);
								BufferedInputStream bis = new BufferedInputStream(fis);
								byte[] buf = new byte[BUF_SIZE];
								long remaining = totalSize - resumeOffset;
								long sent = resumeOffset;

								while (remaining > 0) {
									int chunk = (int) Math.min(buf.length, remaining);
									int read = bis.read(buf, 0, chunk);
									if (read < 0) break;
									out.write(buf, 0, read);
									remaining -= read;
									sent += read;
									printProgress(fileName, sent, totalSize);
								}
							} finally {
								fis.close();
							}
							System.out.println("\n" + in.readUTF());
						} else {
							out.writeBoolean(false);
							System.out.println(in.readUTF());
						}
					} else if (newThread && (msg.equals("get") || msg.equals("put"))) {
						int cmdID = in1.readInt();
						System.out.println("Command ID: " + cmdID);

						if (msg.equals("get")) {
							if (!new File(path + "/" + msg1[1]).exists())
								System.out.println("Error: File does not exist.");
							else
								System.out.println("Your File is being downloaded.");
						} else {
							if (!new File(msg1[1]).exists())
								System.out.println("Error: File does not exist.");
							else
								System.out.println("Your File is being sent");
						}

						// out1/in1 are assigned above and Thread.start() establishes
						// happens-before, so ClientThread.run() sees the correct values.
						System.out.println();
						ClientThread task = new ClientThread(threadSocket, msg, name, tport, cmdID, factory);
						threadList.put(cmdID, task);
						task.start();
						newThread = false;
					} else if (!msg.equals("get") && !msg.equals("put")) {
						System.out.println(msg);
					}
				} else {
					line = "quit";
				}
			} catch (IOException i) {
				System.out.println(i + "\nServer forcibly closed.");
				line = "quit";
			}
		}

		try {
			System.out.println("Closing connection");
			input.close();
			out.close();
			socket.close();
		} catch (IOException ioe) {
			System.out.println(ioe);
		}
	}

	private static void printProgress(String fileName, long done, long total) {
		int pct = total == 0 ? 100 : (int) (done * 100 / total);
		System.out.printf("\r  %s: %3d%%", fileName, pct);
		System.out.flush();
	}

	public void terminate(String name, int tport, int cmdID, SocketFactory factory) {
		try {
			Socket tsocket = factory.createSocket(name, tport);
			DataOutputStream output = new DataOutputStream(tsocket.getOutputStream());
			output.writeInt(cmdID);
			output.close();
			tsocket.close();
		} catch (UnknownHostException e) {
			e.printStackTrace();
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	private class ClientThread extends Thread {
		private Socket socket = null;
		private String name;
		private String line;
		// volatile: written by main thread via setTerm(), read by this thread's run()
		private volatile boolean terminate;
		private int tport;
		private int cmdID;
		private SocketFactory factory;

		public ClientThread(Socket socket, String line, String name, int tport, int cmdID, SocketFactory factory) {
			this.socket = socket;
			this.line = line;
			this.name = name;
			this.tport = tport;
			this.cmdID = cmdID;
			this.factory = factory;
		}

		public void run() {
			try {
				if (line.equals("get")) {
					String fileName1 = in1.readUTF();
					boolean fileExists = in1.readBoolean();

					if (fileExists) {
						long totalSize = in1.readLong();
						File existing = new File(fileName1);
						long resumeOffset = existing.exists() ? existing.length() : 0;
						if (resumeOffset >= totalSize) resumeOffset = 0;
						out1.writeLong(resumeOffset);

						RandomAccessFile raf = new RandomAccessFile(fileName1, "rw");
						boolean terminated = false;
						try {
							raf.seek(resumeOffset);
							byte[] buf = new byte[BUF_SIZE];
							long remaining = totalSize - resumeOffset;
							long received = resumeOffset;

							while (remaining > 0) {
								if (!terminate) {
									int chunk = (int) Math.min(buf.length, remaining);
									in1.readFully(buf, 0, chunk);
									raf.write(buf, 0, chunk);
									remaining -= chunk;
									received += chunk;
									printProgress(fileName1, received, totalSize);
								} else {
									terminate(name, tport, cmdID, factory);
									terminated = true;
									break;
								}
							}
						} finally {
							raf.close();
						}

						if (terminated)
							new File(System.getProperty("user.dir") + "/" + fileName1).delete();
					}
				} else if (line.equals("put")) {
					String fileName = in1.readUTF();
					File file = new File(fileName);

					if (file.exists()) {
						long totalSize = file.length();
						out1.writeBoolean(true);
						out1.writeLong(totalSize);

						long resumeOffset = in1.readLong();
						FileInputStream fis = new FileInputStream(file);
						try {
							if (resumeOffset > 0)
								fis.getChannel().position(resumeOffset);
							BufferedInputStream bis = new BufferedInputStream(fis);
							byte[] buf = new byte[BUF_SIZE];
							long remaining = totalSize - resumeOffset;
							long sent = resumeOffset;

							while (remaining > 0) {
								if (!terminate) {
									int chunk = (int) Math.min(buf.length, remaining);
									int read = bis.read(buf, 0, chunk);
									if (read < 0) break;
									out1.write(buf, 0, read);
									remaining -= read;
									sent += read;
									printProgress(fileName, sent, totalSize);
								} else {
									terminate(name, tport, cmdID, factory);
									break;
								}
							}
						} finally {
							fis.close();
						}
					} else {
						out1.writeBoolean(false);
					}
				}

				System.out.print("\nFile transfer complete.\n\nmyftp> ");
				out1.close();
				in1.close();
				socket.close();
				threadSocket = null;
				interrupt();
			} catch (IOException i) {
				i.printStackTrace();
			}
		}

		public void setTerm(boolean term) {
			terminate = term;
		}
	}

	public static void main(String args[]) {
		if (args.length < 3) {
			System.out.println("Usage: myftp <server-host> <nport> <tport> [--tls]");
			return;
		}
		String machineName = args[0];
		int nport = Integer.parseInt(args[1]);
		int tport = Integer.parseInt(args[2]);
		boolean tls = args.length >= 4 && args[3].equals("--tls");
		new myftp(machineName, nport, tport, tls);
	}
}
